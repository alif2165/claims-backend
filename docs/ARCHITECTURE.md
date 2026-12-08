# Architecture & Decisions

Solution write-up for the claims backend take-home. Read with the [AI working journal](AI_JOURNAL.md), which records who decided what, and the [sequence diagrams](SEQUENCE_DIAGRAMS.md) for every flow.

## 1. Problem and how I decomposed it

Today claims arrive by phone/email, staff work from shared inboxes and spreadsheets, and managers have no live view of outstanding claims or liability. Three actors fall out of the brief:

| Actor | Needs | Built |
|---|---|---|
| Claimant | Report, track, answer information requests, receive decisions | ✅ all four |
| Claims handler | Pick up, assess, request info, settle or reject | ✅ |
| Manager | Team workload and performance, outstanding liability exposure | ✅ (exposure was in the brief but not in my first reading; added in Phase 1) |

The core flow I optimised for: **claimant reports → handler assesses → decision → claimant sees it, manager sees the numbers.**

## 2. Service boundaries: modular monolith

One deployable Spring Boot app (`claims-backend`) made of five modules. Each module is a top-level Java package and owns one responsibility:

| Module | Package | Responsibility | Talks to |
|---|---|---|---|
| **Claims Management** | `claims` | Owns the claim lifecycle: intake, assignment, information requests, reserves, settle/reject. Holds the Claim aggregate and state machine, exposes claimant and handler REST APIs, publishes claim events. | PostgreSQL (read/write, one transaction per command); Kafka (publisher) |
| **Workload & Exposure Reporting** | `workload` | Manager read side: team workload, handler performance, outstanding liability exposure. | PostgreSQL (read-only SQL over the claims tables) |
| **Claimant Notifications** | `notifications` | Turns claim events into messages for the claimant (received, information needed, settled, rejected). | Kafka (consumer group `notifications`) |
| **Policy & Coverage** | `policy` | Policies and the perils they cover (limit and excess per peril). Answers one question for Claims Management: is this incident covered, and up to how much? A local stand-in for the policy administration system. | PostgreSQL (seeded by Flyway); Redis (cache-aside, section 3b); called in-process by Claims Management |
| **Reference Data** | `reference` | Teams, staff and the region this deployment serves (`CLAIMS_REGION`); used for routing claims and checking who may act. | PostgreSQL (seeded by Flyway) |

Shared plumbing (identity headers, error mapping, clock, OpenAPI) lives in `common` and is not a business module.

```mermaid
flowchart LR
    subgraph app["claims-backend (one deployable)"]
        claims["Claims Management<br/>(claims)<br/>lifecycle, REST API"]
        workload["Workload & Exposure Reporting<br/>(workload)<br/>manager views"]
        notifications["Claimant Notifications<br/>(notifications)<br/>claimant messages"]
        policy["Policy & Coverage<br/>(policy)<br/>policies, perils, limits"]
        reference["Reference Data<br/>(reference)<br/>teams, staff, region"]
    end
    pg[("PostgreSQL")]
    redis[("Redis<br/>policy cache")]
    kafka[["Kafka topic<br/>claims.claim-events"]]
    claims -- "JPA, one transaction" --> pg
    claims -- "routing, permissions" --> reference
    claims -- "coverage check (sync)" --> policy
    policy -- "1. cache first" --> redis
    policy -- "2. on a miss" --> pg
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

## 2a. Multi-region: one codebase, deployed per region

Each of the six regions runs its **own deployment** of the same build, with its own PostgreSQL, Kafka and Redis. The region is set at startup:

```bash
CLAIMS_REGION=MY java -jar claims-backend.jar     # or the env var on the region's container / Kubernetes deployment
```

```mermaid
flowchart TB
    build["Same build / image<br/>claims-backend"]
    subgraph sg["Region SG"]
        appSG["claims-backend<br/>CLAIMS_REGION=SG"] --- dbSG[("PostgreSQL SG")]
        appSG --- kSG[["Kafka SG"]]
        appSG --- rSG[("Redis SG")]
    end
    subgraph my["Region MY"]
        appMY["claims-backend<br/>CLAIMS_REGION=MY"] --- dbMY[("PostgreSQL MY")]
        appMY --- kMY[["Kafka MY"]]
        appMY --- rMY[("Redis MY")]
    end
    subgraph more["AU, NZ, HK, TH ..."]
        appX["claims-backend<br/>CLAIMS_REGION=.."]
    end
    build --> appSG
    build --> appMY
    build --> appX
    kSG -. "events carry region" .-> group["Group-level consumer<br/>(future: cross-region exposure)"]
    kMY -.-> group
```

| What the region decides | How |
|---|---|
| Market and currency of every claim | Stamped from `CLAIMS_REGION` and the `claims.regions` catalogue; the report request has no market/currency field, so a claim can't be filed into the wrong region |
| Routing | Team = this region + line of business (`MY-PROPERTY`) |
| Who may act | `StaffDirectory`: staff must belong to a team in this region, else 403 |
| What is visible | Claim lookups, "my claims" and exposure are filtered to the region (defence in depth if a database is ever shared) |
| Events | Kafka envelope carries `region`, so a group consumer can combine all regions |
| Local time in the database | On startup the app sets the region database's default timezone (e.g. `Asia/Singapore`), so Adminer/psql show `20:03+08` instead of `12:03+00`. Storage stays `TIMESTAMPTZ` (an absolute instant); the API keeps returning UTC (`…Z`) |
| Startup safety | App refuses to start if `CLAIMS_REGION` is missing or not in the catalogue |

**Why:** data stays in-region (residency), a failure in one region can't affect another, and region-specific rules or release timing are possible later without forking the code.
**Trade-offs:** six stacks to operate; group-wide reporting (e.g. total exposure across APAC) needs a central consumer of the regional event streams, which is not built yet. The seed migration still carries all regions' teams in every database (unused rows); a region-parameterised seed is the tidier next step.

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
    POLICY ||--o{ POLICY_COVERAGE : "covers (one row per peril)"
    POLICY ||--o{ CLAIM : "claimed against"
```

- **Claim** is the aggregate root; information requests, status history and reserve movements are only changed through it.
- Motor vs property specifics go in a `jsonb` column (`incident_details`): they are displayed, not queried, so normalising them into subtype tables wasn't worth it.
- **Reserve** = the handler's current estimate of what the claim will cost. **Outstanding exposure = sum of reserves on open claims.** Settle/reject release the reserve. Every change is a `reserve_movement` row, so exposure can be explained, not just reported.
- `claim.version` gives optimistic locking.
- **Policy** is its own aggregate: a policy owns its coverages, one row per peril, unique on `(policy_id, peril)`. No row for a peril means it is not covered. A claim references the policy by id (no JPA link across modules) and stores a **snapshot of the coverage check** taken at report time (verdict, issues, limit, excess), so a later policy change can't silently change an open claim.

## 3a. Coverage: how the policy decides settle or reject

A claim names a **peril** (cause of loss). The policy says which perils it covers and, for each, a **limit** (max payout) and an **excess** (the part the customer pays).

| Line of business | Perils |
|---|---|
| MOTOR | ACCIDENTAL_DAMAGE, THEFT, THIRD_PARTY |
| PROPERTY | FIRE, FLOOD, THEFT, ACCIDENTAL_DAMAGE |

**At report (first notice of loss):** the claimant says what happened (line of business, peril, incident date); they don't need a policy number. The backend finds the policy (`PolicyService.resolveForClaim`):
- Look at the claimant's policies in this region for that line of business.
- Exactly one covers the incident → use it. That is how the incident date picks a lapsed policy for an earlier incident and the current one for a later incident.
- More than one covers it → 422 asking for `policyNumber` (e.g. two insured cars). The optional `policyNumber` is only for this.
- None covers it → record the claim against the closest match (fewest coverage issues, then the most recent start date) so a handler can decline it with the right reason.
- *Hard checks, 422:* the peril fits the line of business; the claimant has at least one policy of that line; a given policy number is one of the claimant's policies in this region and is that line (an unknown number, someone else's and another region's all get the same answer, so policy numbers can't be probed).
- *Coverage check, recorded not enforced:* `POLICY_CANCELLED`, `OUTSIDE_POLICY_PERIOD`, `PERIL_NOT_COVERED`. All issues are collected, and the claim is flagged `COVERED` or `NOT_COVERED`. The incident is always on record.

**At decision (handler decides, system enforces):**
- **Settle:** the handler enters the **assessed loss**; the system computes **payout = min(assessed loss − excess, limit)**. Refused (422) if the claim isn't covered, or if the loss doesn't exceed the excess.
- **Reject:** needs a reason code. `POLICY_CANCELLED`, `OUTSIDE_POLICY_PERIOD` and `PERIL_NOT_COVERED` must match the coverage check, so a covered claim can't be declined as "not covered". `BELOW_EXCESS` (loss within the excess) and `OTHER` (a note is required) cover the rest. The claimant gets the code and its wording.

Example: SG-PROP-0001 covers FIRE (limit 500,000, excess 1,000) but not FLOOD. A fire assessed at 600,000 pays 500,000; a flood claim can only be rejected as `PERIL_NOT_COVERED`.

**Why not auto-reject uncovered claims:** insurers record every incident and have a person confirm coverage before declining (complaints and regulators look at declines). The system still makes it impossible to pay what the policy doesn't allow. Auto-decline for clear-cut cases is a later step.

## 3b. Policy cache (cache-aside, Redis)

Policies change rarely but are read on every claim report and every `GET /api/policies/mine`, so they are cached in Redis (`PolicyCache`):

1. Read `claims:<region>:policies:holder:<customerId>` from Redis.
2. **Hit:** use it; Postgres isn't touched.
3. **Miss:** load the customer's policies with their coverages from Postgres, write them to Redis with a TTL, return them.

```mermaid
flowchart LR
    req["Claim report /<br/>policies/mine"] --> cache{"Redis:<br/>customer's policies?"}
    cache -- "hit" --> use["use cached policies"]
    cache -- "miss" --> db[("Postgres:<br/>policy + coverage")]
    db --> put["SET key (TTL 30m)"] --> use
    cache -. "Redis down" .-> db2[("Postgres")] --> use
```

| Choice | Why |
|---|---|
| One entry per customer (all their policies and coverages) | Serves both the claim report (filtered by line of business in memory) and "my policies" from one key; a customer holds a handful of policies |
| Stored as `PolicySnapshot` JSON, not the JPA entity | No Hibernate proxies or lazy collections in the cache; the coverage rules live on the snapshot, so cached and fresh policies behave the same |
| TTL `CLAIMS_POLICY_CACHE_TTL`, default 30 minutes | There is no policy-change API yet, so the TTL bounds staleness; `PolicyCache.evict(customerId)` is the hook for when policies can change |
| Customers with no policy are not cached | A policy bought a minute ago is found at once |
| Redis down → read Postgres, no write-back; 500 ms timeouts | The cache only speeds things up; it must never block a claim |
| Redis shown in `/actuator/health` (DOWN when unreachable), but left out of the liveness and readiness probes (`/actuator/health/liveness`, `/readiness` = app state + db) | Monitoring and alerts see a cache outage, while orchestrators, which act on the probes, don't restart or drain every instance over it |
| Key carries the region; one Redis per region | Matches the per-region deployment; a shared Redis would still keep regions apart |

**Trade-off:** a policy cancelled or changed in the database can still look unchanged for up to the TTL. The claim keeps the coverage check it was reported with, and a handler reviews every claim before deciding, so the risk is small. With a real policy system, a policy-changed event would call `evict`.

## 4. Claims lifecycle

```mermaid
stateDiagram-v2
    [*] --> SUBMITTED: claimant reports
    SUBMITTED --> IN_REVIEW: handler picks up
    IN_REVIEW --> AWAITING_INFORMATION: handler requests info
    AWAITING_INFORMATION --> IN_REVIEW: claimant responds
    IN_REVIEW --> SETTLED: handler settles (covered, loss above excess)
    IN_REVIEW --> REJECTED: handler rejects (reason code)
    AWAITING_INFORMATION --> REJECTED: handler rejects (e.g. no response)
    SUBMITTED --> WITHDRAWN: claimant withdraws
    IN_REVIEW --> WITHDRAWN: claimant withdraws
    AWAITING_INFORMATION --> WITHDRAWN: claimant withdraws
    SETTLED --> [*]
    REJECTED --> [*]
    WITHDRAWN --> [*]
```

| Rule | Where |
|---|---|
| Allowed transitions | one table in `ClaimStatus`; tested for all 36 pairs |
| Only a handler in the claim's team can pick it up | `Claim.assignTo` |
| Only the assigned handler can request info / reserve / decide | `Claim.requireAssignedHandler` |
| Only the claimant who owns the claim can answer, once | `Claim.provideInformation` |
| Settle only if covered; payout = min(loss − excess, limit) | `Claim.settle` |
| Reject needs a reason code that matches the coverage check | `Claim.reject` |
| Coverage rules (cancelled, period, peril) | `Policy.checkCoverage` |
| Every transition is audited and emits an event | `Claim.transitionTo` (single choke point) |
| Two handlers can't both pick up | `@Version` → 409 |
| Only a manager of the claim's team can reassign, to a handler in that team; any open claim | `Claim.reassign` |
| Only the claimant can withdraw, from any open status; reserve released | `Claim.withdraw` |
| Rejecting or withdrawing cancels open information requests | `InformationRequest.cancel` |
| Staff can only view claims of their own team | `ClaimQueryService.getClaim` |

I proposed a separate APPROVED state before SETTLED; the decision was to settle directly for now (journal). No state-machine library: five states read better as code.

## 5. Synchronous vs event-driven

**Rule:** if the user waits for the answer, including a refusal ("someone already picked this up", "not allowed in this state"), it is REST. If it is a side effect that can lag by seconds, it is Kafka.

| REST (sync) | Kafka (async) |
|---|---|
| All claimant, handler and manager commands and queries | `claims.claim-events`, key = claim id, 3 partitions |
| | 9 event types: ClaimReported, ClaimAssigned, ClaimReassigned, InformationRequested, InformationProvided, ReserveChanged, ClaimSettled, ClaimRejected, ClaimWithdrawn |
| | Consumer: Claimant Notifications (group `notifications`); dedupes on eventId |

- **Publish after commit** (`@TransactionalEventListener(AFTER_COMMIT)`): consumers never see an event for a rolled-back change. **Accepted gap:** a crash between commit and send loses the event. Fix: transactional outbox.
- The **coverage check is synchronous** (an in-process call to Policy & Coverage today): the claimant is told at once if the policy isn't theirs. If the policy system were separate, this would be a REST call with a timeout and circuit breaker, falling back to "record the claim, check coverage later".
- `ClaimReported` carries the policy number, peril and coverage verdict; `ClaimSettled` carries the assessed loss, excess and payout; `ClaimRejected` carries the reason code.
- Producer `acks=all` + idempotence. Per-claim ordering via the key (asserted in the integration test).
- With workload served by SQL (below), Kafka currently has one consumer. Its value is as the integration point: reporting, fraud or payments can subscribe without changing Claims Management.

## 6. Read/write profile

| Concern | Profile | Design |
|---|---|---|
| Claim commands | Low volume, must be consistent | Normalised tables, one transaction per command, optimistic locking |
| Handler queue / my claims | Frequent, must be accurate (you can't pick up a stale claim) | Direct queries, indexes `(team_id, status, reported_at)` and `(assigned_handler_id, status)` |
| Claimant tracking | Frequent, single claim | By id; `(claimant_id, reported_at)` for "my claims" |
| Policy lookup (claim report, my policies) | Read on every report, changes rarely | Redis cache-aside per customer, TTL 30 min, Postgres on a miss (section 3b) |
| Manager workload / exposure | Aggregate-heavy, can tolerate lag | SQL aggregates over the claims tables (decision Q3b), `(status, market, line_of_business)` index. At scale: Kafka-fed projection or read replica |

## 7. Assumptions

- Identity is stubbed via `X-Actor-Id` / `X-Actor-Role`; roles and ownership are still enforced.
- The six region codes (`AU, NZ, SG, HK, MY, TH`) and their currencies are placeholders in config; each region needs seeded teams.
- One team per region + line of business; one handler per claim; claimants are created on first report.
- Claims are in the region's local currency (taken from config, not the request); no FX.
- Timestamps are stored as absolute instants (`TIMESTAMPTZ`) and displayed in the region's local timezone in its database; the API returns UTC and clients convert for display.
- Staff belong to exactly one region and can only use that region's deployment.
- Handlers and managers can only view claims of their own team; managers see their own team's workload/performance and the region's exposure.
- A claim can be rejected from IN_REVIEW or AWAITING_INFORMATION (so it isn't stuck when the claimant never answers); it can't be settled while information is outstanding.
- Reassigning is a manager action; a handler can't hand a claim back to the queue themselves.
- A browser front end is expected on another origin; allowed origins are configuration (`CLAIMS_CORS_ALLOWED_ORIGINS`).
- Policies: the holder is identified by the claimant's id, which is how the backend finds a claimant's policies without a policy number; a CANCELLED policy is treated as void (no cancellation date modelled); a LAPSED policy still covers incidents inside its period; one limit and one excess per peril, per claim (no annual aggregate limits); the claim's currency is the policy's.
- Claims reported before the policy module existed have no coverage check; they can be rejected but not settled.
- Policies may be up to 30 minutes stale in the cache (configurable); acceptable because a handler reviews every claim.

## 8. Not built (and why)

| Not built | Why |
|---|---|
| Real authentication / authorisation | Infrastructure, not domain; the resolver is the seam to swap in JWT |
| Document / photo upload | Needs blob storage; requests are text for now |
| Policy administration (issuing, premiums, endorsements, renewals), payments, fraud checks | External systems; `policy` is a small read-only stand-in for coverage decisions |
| Auto-decline of uncovered claims, annual aggregate limits, multiple insured items per policy | Kept the handler in the loop; cut for time |
| APPROVED state, authority limits, reopen | Cut for time (decisions in journal) |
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
7. **Group-level view across regions:** a central consumer of each region's events for APAC-wide exposure; region-parameterised seed data.
8. **Real policy system integration:** replace the local `policy` tables with a REST client to the policy administration system (timeout, circuit breaker, the Redis cache in front); evict cached policies on its policy-changed events; add aggregate limits per policy year.
9. Upgrade to Spring Boot 4.x (3.5's open-source support ended June 2026).

## 10. Tests

110 tests (`./mvnw test`, needs Docker):
- **Unit:** exhaustive transition matrix; claim rules (payout = loss − excess capped at limit, below-excess, uncovered claims, reason codes); coverage rules (cancelled, outside period, peril not covered, lapsed but in period); which policy a claim falls under (incident date, closest match, ambiguity).
- **Integration (Testcontainers Postgres + Kafka + Redis, deployed as region SG):** full flow including the 7 events in order on the topic and the claimant notification; concurrent pick-up gives exactly one 200 and one 409; workload/exposure figures and team isolation; staff from another region get 403; the policy decides the outcome (hard checks give 422, an uncovered claim can't be settled and can only be rejected for the reason the check found); reassign and withdraw; staff see only their team's claims; manager views refuse other teams, other regions, non-managers and a handler posing as a manager; policies are served from Redis after the first read (with a TTL) and re-read from Postgres after eviction.
- **Policy cache:** a hit skips Postgres; a miss loads and caches with the TTL; Redis down or an unreadable entry falls back to Postgres without failing the request; Redis appears in `/actuator/health` but not in the liveness/readiness probes.
- **Web layer (`@WebMvcTest`, services mocked):** validation (400), identity (401) and mapping of domain errors to 403/404/409/422 problem+json; CORS preflight.
- **Notifications:** a redelivered event notifies once; unreadable messages are skipped rather than retried forever.
- Not done: contract tests, load tests.

## 11. How AI was used

AI (Claude) drafted the architecture options, wrote most of the code and tests, and ran them. I set the process (phased, approval-gated), made the scoping calls, challenged the monolith recommendation, and overrode two recommendations (direct SQL instead of a Kafka projection; no APPROVED state). After the first build I spotted that the design had no policy or coverage and asked for it: the AI proposed the Policy & Coverage module, I added theft and accidental damage to motor, and chose "handler decides, system enforces" over auto-reject. I also asked for policies to be cached in Redis with the cache-aside pattern, since they rarely change. Details in [AI_JOURNAL.md](AI_JOURNAL.md). Commits carry a `Co-Authored-By: Claude` trailer.
