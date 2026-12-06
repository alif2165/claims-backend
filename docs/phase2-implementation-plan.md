# Phase 2: Implementation Plan (APPROVED 2026-12-06)

Built on the Phase 1 decisions (see `phase1-architecture.md`, decisions table).

## Updated lifecycle (after Q8)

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
Both SETTLED and REJECTED are the claimant's "decision". Reserve (estimated liability) can be set/changed while IN_REVIEW or AWAITING_INFORMATION; it goes to 0 on settle/reject.

## 1. Stack and versions

| Item | Choice | Why |
|---|---|---|
| Java | 21 (LTS) | Records, pattern matching, virtual threads available. |
| Spring Boot | **3.5.16** | Your stated preference (3.x). **Flag:** 3.5 is the last 3.x line and its open-source support ended 30 Jun 2026; 3.5.16 is the final OSS patch. Current line is 4.2. Defensible as "the stack I'm fastest in under a time box"; upgrading to 4.x is a "more time" item. |
| Build | Maven (wrapper committed) | Most common in Spring shops; zero setup for reviewers. |
| DB | PostgreSQL 16 (Docker) + Flyway | Same engine locally and in tests; Flyway makes the schema reviewable as SQL. H2 rejected: dialect drift, and we're on Docker anyway. |
| Messaging | Kafka (apache/kafka image, single-node KRaft) + Spring Kafka, JSON payloads | No ZooKeeper; JSON is readable in the demo. |
| API docs | springdoc-openapi (Swagger UI) | Cheap, helps the walkthrough demo. |
| Tests | JUnit 5, AssertJ, Spring Boot Test, Testcontainers (Postgres + Kafka) | Real infra in integration tests. |
| No Lombok | records for DTOs/events | Fewer annotations to defend line by line. |

## 2. Project structure

```
chubb-claims-backend/
├── pom.xml, mvnw, Dockerfile (multi-stage), docker-compose.yml (postgres, kafka, app)
├── README.md                      run + demo instructions
├── docs/ ARCHITECTURE.md, AI_JOURNAL.md, demo.http
└── src/main/java/com/chubb/apac/claims/
    ├── ClaimsApplication.java
    ├── common/        ActorContext (header resolver), Role, ApiExceptionHandler (RFC 7807 problem+json)
    ├── reference/     Team, StaffMember, MarketProperties (@ConfigurationProperties list of markets)
    ├── claims/
    │   ├── domain/    Claim (aggregate), ClaimStatus (transition table), InformationRequest,
    │   │              ClaimStatusHistory, ReserveMovement, LineOfBusiness
    │   ├── application/ ClaimCommandService, ClaimQueryService
    │   ├── api/       ClaimantController, HandlerController, request/response records
    │   ├── events/    ClaimEvent (sealed interface + records), KafkaClaimEventPublisher
    │   └── persistence/ Spring Data repositories
    ├── workload/      WorkloadController, WorkloadQueryService (read-only SQL aggregates over claims tables)
    └── notifications/ ClaimNotificationListener (@KafkaListener → logs the claimant message)
```
**Trade-off from Q3(b):** `workload` reads the `claims` tables directly (read-only). That couples the two modules at the schema level; documented as the first thing to change if workload is extracted.

## 3. Schema (Flyway `V1__schema.sql`, seed in `V2__reference_data.sql`)

| Table | Columns (main) | Indexes |
|---|---|---|
| `team` | id, name, market, line_of_business | |
| `staff_member` | id, name, role (HANDLER/MANAGER), team_id | |
| `claimant` | id, name, email, phone | |
| `claim` | id (UUID), claim_number (unique, e.g. `CLM-SG-2026-000123`), policy_number, claimant_id, market, line_of_business, incident_date, incident_description, incident_details (jsonb), status, team_id, assigned_handler_id, currency, current_reserve, settled_amount, decision_reason, reported_at, assigned_at, decided_at, version | `(team_id, status, reported_at)` handler queue; `(assigned_handler_id, status)` my claims; `(status, market, line_of_business)` exposure |
| `information_request` | id, claim_id, requested_by, question, response, status, requested_at, answered_at | `(claim_id, status)` |
| `claim_status_history` | id, claim_id, from_status, to_status, actor_id, actor_role, note, occurred_at | `(claim_id, occurred_at)` |
| `reserve_movement` | id, claim_id, previous_amount, new_amount, set_by, reason, occurred_at | `(claim_id)` |

Seed: one team per (market, LoB) for the configured markets, 2 handlers + 1 manager per team. Markets config placeholder: `AU, NZ, SG, HK, MY, TH` (**assumption**, swap in the real six).
Claimants: created on first report from the request body (id from `X-Actor-Id`).

## 4. REST endpoints (all JSON, errors as problem+json)

Headers on every call: `X-Actor-Id`, `X-Actor-Role` (CLAIMANT / HANDLER / MANAGER).

| Who | Method & path | Purpose | Status codes |
|---|---|---|---|
| Claimant | `POST /api/claims` | Report incident → SUBMITTED, routed to team | 201, 400 (validation / unknown market) |
| Claimant | `GET /api/claims/mine` | My claims | 200 |
| Any (owner/staff) | `GET /api/claims/{id}` | Status, timeline, open info requests, decision | 200, 403, 404 |
| Claimant | `POST /api/claims/{id}/information-requests/{reqId}/response` | Answer → IN_REVIEW | 200, 409 |
| Handler | `GET /api/handler/queue?page=` | Unassigned SUBMITTED claims for my team, oldest first | 200 |
| Handler | `GET /api/handler/claims` | My open claims | 200 |
| Handler | `POST /api/claims/{id}/assign` | Pick up → IN_REVIEW | 200, 409 (already taken / wrong state) |
| Handler | `POST /api/claims/{id}/information-requests` | Ask claimant → AWAITING_INFORMATION | 201, 409 |
| Handler | `PUT /api/claims/{id}/reserve` | Set estimated liability | 200, 409 |
| Handler | `POST /api/claims/{id}/settle` | Decision: settle with amount → SETTLED | 200, 409 |
| Handler | `POST /api/claims/{id}/reject` | Decision: reject with reason → REJECTED | 200, 409 |
| Manager | `GET /api/teams/{teamId}/workload` | Counts by status, open claims per handler, oldest unassigned age | 200 |
| Manager | `GET /api/teams/{teamId}/performance?from=&to=` | Decisions per handler, avg report→decision time | 200 |
| Manager | `GET /api/exposure?groupBy=market\|lineOfBusiness\|team` | Sum of reserves on open claims, per currency | 200 |

## 5. Kafka

- Topic `claims.claim-events`, 3 partitions, key = claimId (per-claim ordering).
- Envelope: `eventId`, `eventType`, `claimId`, `claimNumber`, `occurredAt`, `actorId`, `payload`.
- Events: `ClaimReported`, `ClaimAssigned`, `InformationRequested`, `InformationProvided`, `ReserveChanged`, `ClaimSettled`, `ClaimRejected`.
- Publishing: domain service raises a Spring application event in the transaction; `@TransactionalEventListener(AFTER_COMMIT)` sends to Kafka. **Known gap:** crash between commit and send loses the event (Q4); outbox is the fix.
- Consumer: `notifications` group, handles claimant-facing events (ClaimReported, InformationRequested, ClaimSettled, ClaimRejected), logs the message it would send. Dedupe on `eventId` is in-memory only (noted).
- **Honest note for the walkthrough:** with Q3(b), Kafka's only consumer is notifications. The case for Kafka is that the event stream is the integration point for future consumers (reporting, fraud, payments) without changing `claims`.

## 6. Testing (under time pressure)

| Level | What | Why |
|---|---|---|
| Unit | `ClaimStatus` transition table: every (from, to) pair, parameterised | The business rules live here; cheap and exhaustive. |
| Unit | `Claim` guards: wrong handler, missing reason, amount ≤ 0, wrong role | Rules the panel will poke at. |
| Integration (Testcontainers Postgres + Kafka) | Happy path: report → pick up → request info → respond → reserve → settle; assert DB, history rows, event on topic | Proves the whole flow incl. Kafka. |
| Integration | Two handlers pick up the same claim: one 200, one 409 | Proves optimistic locking. |
| Integration | Workload + exposure numbers after a few claims | Proves the manager SQL. |
| Skipped | Controller slice tests, contract tests, load tests | Time; covered by the integration test. |

## 7. Ordered steps (~3h), one or more commits each

| # | Step | Est. | Commit(s) |
|---|------|------|-----------|
| 0 | Create private repo `chubb-claims-backend` on your GitHub; commit docs + journal so far | 5m | `docs: add Phase 1 architecture, Phase 2 plan and AI journal` |
| 1 | Scaffold: pom, wrapper, app class, docker-compose (pg + kafka), Dockerfile, health check | 15m | `chore: scaffold Spring Boot 3.5 service with Docker Compose` |
| 2 | Flyway schema + reference data + markets config | 20m | `feat(db): claims schema and seeded teams/staff` |
| 3 | Domain: Claim aggregate, ClaimStatus transitions, history, info requests, reserves + unit tests | 30m | `feat(claims): claim aggregate and lifecycle state machine` / `test(claims): exhaustive transition tests` |
| 4 | REST: actor headers, claimant + handler endpoints, problem+json errors | 30m | `feat(api): claimant endpoints` / `feat(api): handler endpoints` |
| 5 | Events: publisher after commit + notifications consumer | 20m | `feat(events): publish claim lifecycle events to Kafka` / `feat(notifications): consume claimant-facing events` |
| 6 | Manager: workload, performance, exposure queries + endpoints | 20m | `feat(workload): team workload, performance and exposure` |
| 7 | Integration tests (Testcontainers) | 25m | `test: end-to-end claim flow and concurrent pick-up` |
| 8 | README, ARCHITECTURE.md (diagrams, trade-offs, "more time"), demo.http, journal | 20m | `docs: architecture write-up, demo script, run guide` |

Buffer ≈ 15–25m. If time runs short, cut in this order: performance endpoint → notifications consumer → Swagger UI. Never cut: state machine tests, e2e test.

## 8. How Phase 3 will run (default, per "assume and proceed")

- I write the code and run the tests in my environment, push each step to the repo, and post a short summary per checkpoint with the key code, why, and trade-offs. Checkpoints: after step 3 (domain), after step 5 (APIs + events), after step 8 (done).
- Commits are authored as you (GitHub noreply address, not your personal email) with a `Co-Authored-By: Claude` trailer, which makes the AI usage visible to the panel. Say if you'd rather drop the trailer.
- You run it locally with `docker compose up --build`.
