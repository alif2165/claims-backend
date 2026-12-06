# Architecture & Decisions

Solution write-up for the claims backend take-home. Read with the [AI working journal](AI_JOURNAL.md), which records who decided what.

## 1. Problem and how I decomposed it

Today claims arrive by phone/email, staff work from shared inboxes and spreadsheets, and managers have no live view of outstanding claims or liability. Three actors fall out of the brief:

| Actor | Needs | Built |
|---|---|---|
| Claimant | Report, track, answer information requests, receive decisions | ✅ all four |
| Claims handler | Pick up, assess, request info, settle or reject | ✅ |
| Manager | Team workload and performance, outstanding liability exposure | ✅ (exposure was in the brief but not in my first reading; added in Phase 1) |

The core flow I optimised for: **claimant reports → handler assesses → decision → claimant sees it, manager sees the numbers.**

## 2. Service boundaries: modular monolith

One deployable Spring Boot app (`claims-backend`) made of four modules. Each module is a top-level Java package and owns one responsibility:

| Module | Package | Responsibility | Talks to |
|---|---|---|---|
| **Claims Management** | `claims` | Owns the claim lifecycle: intake, assignment, information requests, reserves, settle/reject. Holds the Claim aggregate and state machine, exposes claimant and handler REST APIs, publishes claim events. | PostgreSQL (read/write, one transaction per command); Kafka (publisher) |
| **Workload & Exposure Reporting** | `workload` | Manager read side: team workload, handler performance, outstanding liability exposure. | PostgreSQL (read-only SQL over the claims tables) |
| **Claimant Notifications** | `notifications` | Turns claim events into messages for the claimant (received, information needed, settled, rejected). | Kafka (consumer group `notifications`) |
| **Reference Data** | `reference` | Teams, staff and the configured markets; used for routing claims and checking who may act. | PostgreSQL (seeded by Flyway) |

Shared plumbing (identity headers, error mapping, clock, OpenAPI) lives in `common` and is not a business module.

```mermaid
flowchart LR
    subgraph app["claims-backend (one deployable)"]
        claims["Claims Management<br/>(claims)<br/>lifecycle, REST API"]
        workload["Workload & Exposure Reporting<br/>(workload)<br/>manager views"]
        notifications["Claimant Notifications<br/>(notifications)<br/>claimant messages"]
        reference["Reference Data<br/>(reference)<br/>teams, staff, markets"]
    end
    pg[("PostgreSQL")]
    kafka[["Kafka topic<br/>claims.claim-events"]]
    claims -- "JPA, one transaction" --> pg
    claims -- "routing, permissions" --> reference
    reference --> pg
    workload -- "read-only SQL" --> pg
    claims -- "events after commit" --> kafka
    kafka -- "consumer group: notifications" --> notifications
```

**Why not microservices** (challenged twice during the sprint, see journal):
- A state change, its audit row and its reserve change must succeed or fail together. In one process that is one ACID transaction; across services it is a saga with compensations.
- Microservices add network calls, which is where cascading failure starts. Circuit breakers (Resilience4j) are the right mitigation once there are services, but they fail fast rather than make the call succeed, and a monolith has no remote calls to protect.
- One developer, 3 hours: every extra service costs a build, DB, contract and tests that would come out of domain logic.

**Why still modular:** Claimant Notifications only reads the JSON on the topic, never Claims Management's classes or tables, so it can be lifted into its own service unchanged. **Scaling path:** extract Claimant Notifications (and later Workload & Exposure Reporting) as services, add circuit breakers on any synchronous calls between them, run on Kubernetes.

## 3. Data model

```mermaid
erDiagram
    TEAM ||--o{ STAFF_MEMBER : has
    TEAM ||--o{ CLAIM : "queue for"
    STAFF_MEMBER ||--o{ CLAIM : "assigned handler"
    CLAIMANT ||--o{ CLAIM : reports
    CLAIM ||--o{ INFORMATION_REQUEST : has
    CLAIM ||--o{ CLAIM_STATUS_HISTORY : "audit trail"
    CLAIM ||--o{ RESERVE_MOVEMENT : "liability changes"
```

- **Claim** is the aggregate root; information requests, status history and reserve movements are only changed through it.
- Motor vs property specifics go in a `jsonb` column (`incident_details`): they are displayed, not queried, so normalising them into subtype tables wasn't worth it.
- **Reserve** = the handler's current estimate of what the claim will cost. **Outstanding exposure = sum of reserves on open claims.** Settle/reject release the reserve. Every change is a `reserve_movement` row, so exposure can be explained, not just reported.
- `claim.version` gives optimistic locking. Policy number is free text (no policy system in scope).

## 4. Claims lifecycle

```mermaid
stateDiagram-v2
    [*] --> SUBMITTED: claimant reports
    SUBMITTED --> IN_REVIEW: handler picks up
    IN_REVIEW --> AWAITING_INFORMATION: handler requests info
    AWAITING_INFORMATION --> IN_REVIEW: claimant responds
    IN_REVIEW --> SETTLED: handler settles (amount > 0)
    IN_REVIEW --> REJECTED: handler rejects (reason required)
    SETTLED --> [*]
    REJECTED --> [*]
```

| Rule | Where |
|---|---|
| Allowed transitions | one table in `ClaimStatus`; tested for all 25 pairs |
| Only a handler in the claim's team can pick it up | `Claim.assignTo` |
| Only the assigned handler can request info / reserve / decide | `Claim.requireAssignedHandler` |
| Only the claimant who owns the claim can answer, once | `Claim.provideInformation` |
| Reject needs a reason; settle needs amount > 0 | `Claim.reject` / `Claim.settle` |
| Every transition is audited and emits an event | `Claim.transitionTo` (single choke point) |
| Two handlers can't both pick up | `@Version` → 409 |

I proposed a separate APPROVED state before SETTLED; the decision was to settle directly for now (journal). No state-machine library: five states read better as code.

## 5. Synchronous vs event-driven

**Rule:** if the user waits for the answer, including a refusal ("someone already picked this up", "not allowed in this state"), it is REST. If it is a side effect that can lag by seconds, it is Kafka.

| REST (sync) | Kafka (async) |
|---|---|
| All claimant, handler and manager commands and queries | `claims.claim-events`, key = claim id, 3 partitions |
| | 7 event types: ClaimReported, ClaimAssigned, InformationRequested, InformationProvided, ReserveChanged, ClaimSettled, ClaimRejected |
| | Consumer: Claimant Notifications (group `notifications`); dedupes on eventId |

- **Publish after commit** (`@TransactionalEventListener(AFTER_COMMIT)`): consumers never see an event for a rolled-back change. **Accepted gap:** a crash between commit and send loses the event. Fix: transactional outbox.
- Producer `acks=all` + idempotence. Per-claim ordering via the key (asserted in the integration test).
- With workload served by SQL (below), Kafka currently has one consumer. Its value is as the integration point: reporting, fraud or payments can subscribe without changing Claims Management.

## 6. Read/write profile

| Concern | Profile | Design |
|---|---|---|
| Claim commands | Low volume, must be consistent | Normalised tables, one transaction per command, optimistic locking |
| Handler queue / my claims | Frequent, must be accurate (you can't pick up a stale claim) | Direct queries, indexes `(team_id, status, reported_at)` and `(assigned_handler_id, status)` |
| Claimant tracking | Frequent, single claim | By id; `(claimant_id, reported_at)` for "my claims" |
| Manager workload / exposure | Aggregate-heavy, can tolerate lag | SQL aggregates over the claims tables (decision Q3b), `(status, market, line_of_business)` index. At scale: Kafka-fed projection or read replica |

## 7. Assumptions

- Identity is stubbed via `X-Actor-Id` / `X-Actor-Role`; roles and ownership are still enforced.
- The six market codes (`AU, NZ, SG, HK, MY, TH`) are placeholders in config; each needs seeded teams.
- One team per market + line of business; one handler per claim; claimants are created on first report.
- One currency per claim; exposure is reported per currency (no FX).
- Staff can view any claim; managers see their own team's workload/performance and portfolio-wide exposure.
- A claim can only be rejected from IN_REVIEW (not while awaiting information).

## 8. Not built (and why)

| Not built | Why |
|---|---|
| Real authentication / authorisation | Infrastructure, not domain; the resolver is the seam to swap in JWT |
| Document / photo upload | Needs blob storage; requests are text for now |
| Policy validation, payments, fraud checks | External systems |
| APPROVED state, authority limits, withdraw, reopen, reassign | Cut for time (decisions in journal) |
| SLA timers / escalation, auto-close when the claimant doesn't respond | Scheduler + rules; next after the outbox |
| Transactional outbox, DLQ, schema registry | Agreed trade-off for the time box |
| Separate services, Kubernetes, CI/CD | Monolith decision (section 2) |

## 9. With more time (in order)

1. **Transactional outbox** to close the commit/publish gap.
2. **Real auth** (OAuth2/JWT resource server) replacing the header resolver.
3. **Authority limits + APPROVED state**: settlements above a handler's limit need a manager.
4. **SLA timers**: escalate unassigned claims, nudge or auto-close unanswered information requests.
5. **Workload projection from Kafka** (or a read replica) so dashboards stop touching the write DB; then extract Claimant Notifications and Workload & Exposure Reporting as services with circuit breakers, on Kubernetes.
6. DLQ + retry policy on consumers; persistent dedupe store.
7. Upgrade to Spring Boot 4.x (3.5's open-source support ended June 2026).

## 10. Tests

42 tests (`./mvnw test`, needs Docker):
- **Unit:** exhaustive transition matrix; aggregate rules.
- **Integration (Testcontainers Postgres + Kafka):** full flow including the 7 events in order on the topic and the claimant notification; concurrent pick-up gives exactly one 200 and one 409; workload/exposure figures and team isolation.
- Not done: controller slice tests, contract tests, load tests.

## 11. How AI was used

AI (Claude) drafted the architecture options, wrote most of the code and tests, and ran them. I set the process (phased, approval-gated), made the scoping calls, challenged the monolith recommendation, and overrode two recommendations (direct SQL instead of a Kafka projection; no APPROVED state). Details in [AI_JOURNAL.md](AI_JOURNAL.md). Commits carry a `Co-Authored-By: Claude` trailer.
