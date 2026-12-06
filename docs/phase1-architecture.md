# Phase 1: Architecture & Prioritisation (APPROVED with changes, 2026-12-06)

## Decisions Ali made on the draft
| Q | Decision |
|---|----------|
| 1 | Assume and proceed on small ambiguities (state the assumption, don't stop). |
| 2 | Manager persona + liability exposure **in** MVP. |
| 3 | Workload/exposure via **direct SQL** on the claims tables (option b), not a Kafka projection. Kafka feeds notifications only. |
| 4 | Publish events **after commit**; dual-write gap documented, outbox is a "more time" item. |
| 5 | Actor stubbed via `X-Actor-Id` / `X-Actor-Role` headers. |
| 6 | Policy number is **free text**. |
| 7 | Markets are a **configurable list**. |
| 8 | **No separate APPROVED state**: the decision settles the claim directly. |
| 9 | Authority limits and claimant withdraw are **out**. |
| 10 | Runs locally on **Docker**; code goes to a **new GitHub repo on Ali's account** with a series of meaningful commits. |

Sections below are the original draft; where they differ from this table, the table wins.

Stack: Java 21 + Spring Boot 3.x. Sources: Ali's brief in the project thread, `V2_BackEnd_candidate_assessment_brief.docx`, `Assessment Guidelines & Expectations.docx`.

## 0. What the documents add to (or conflict with) the thread brief

| # | Source | Point | Impact |
|---|--------|-------|--------|
| 1 | Guidelines, tip 5 | "Write down your interpretation of anything ambiguous **and proceed**." | Conflicts with "do not make any assumptions, stop and ask". Proposed: ask now in one batch, then proceed on recorded defaults. |
| 2 | Brief, Background | "Managers have no real-time picture of outstanding claims or **liability exposure**." Also: "What does the system need to know about outstanding liability exposure?" | A third persona (manager) and an exposure concern that the thread brief omits. Included below via reserves. |
| 3 | Brief, questions | "What is the **read/write profile** of each concern?" and "What does a claims officer need to retrieve **efficiently**?" | Drives the CQRS-lite split (section 3) and the indexes on the claim table. |
| 4 | Brief, Deliverables | Journal must be **committed alongside the code**; commit history must be **meaningful**. | Journal lives in the repo as `docs/AI_JOURNAL.md`; small commits per step. |
| 5 | Guidelines | Submission is a **ZIP** with a Markdown write-up (architecture, approach, trade-offs) + journal + diagrams. | Need `README.md` (run instructions) + `docs/ARCHITECTURE.md` at the end. |
| 6 | Brief, Walkthrough | 15–20 min demo + "why not X?" + "what would you do with more time?" | Section 6 (not building) doubles as the "more time" answer. Need a demo script (curl/HTTP file). |
| 7 | Brief, Notes | "You sign off every line you submit." | Keep code small enough to defend line by line. |

## 1. Core domain entities

```mermaid
erDiagram
    TEAM ||--o{ STAFF_MEMBER : has
    TEAM ||--o{ CLAIM : "owns workload"
    STAFF_MEMBER ||--o{ CLAIM : "assigned handler"
    CLAIMANT ||--o{ CLAIM : reports
    CLAIM ||--o{ INFORMATION_REQUEST : has
    CLAIM ||--o{ CLAIM_STATUS_HISTORY : "audit trail"
    CLAIM ||--o{ RESERVE_MOVEMENT : "liability changes"
```

| Entity | Key fields | Notes |
|--------|-----------|-------|
| **Claim** (aggregate root) | id, claimNumber, policyNumber, claimantId, market, lineOfBusiness (MOTOR/PROPERTY), incidentDate, incidentDescription, incidentDetails (JSON), status, assignedHandlerId, teamId, currency, currentReserve, settledAmount, decisionReason, reportedAt, decidedAt, closedAt, version | `version` = optimistic locking so two handlers can't pick up the same claim. Motor vs property specifics in a JSON column rather than two subtype tables. |
| **InformationRequest** | id, claimId, requestedBy, question, response, status (OPEN/ANSWERED), requestedAt, answeredAt | Child of Claim; drives AWAITING_INFORMATION. |
| **ClaimStatusHistory** | id, claimId, fromStatus, toStatus, actorId, actorRole, note, occurredAt | Append-only audit. Gives claimant timeline + cycle-time metrics. |
| **ReserveMovement** | id, claimId, amount, previousAmount, setBy, reason, occurredAt | Reserve = handler's estimate of what the claim will cost. Outstanding exposure = sum of current reserves on open claims. |
| **Claimant** | id, name, email, phone | Thin. Identity is stubbed (no auth). |
| **StaffMember** | id, name, role (HANDLER/MANAGER), teamId | Seeded reference data. |
| **Team** | id, name, market, lineOfBusiness | Seeded. Routing: new claim → team matching market + LoB. |
| *Policy* | — | **Not modelled** (proposed): policyNumber is a reference string. See question 6. |

## 2. Service boundaries: modular monolith

One deployable Spring Boot app, three modules (top-level packages) with enforced rules:

| Module | Responsibility | Writes | Reads |
|--------|---------------|--------|-------|
| `claims` | Intake, lifecycle/state machine, info requests, reserves, decisions. Owns the claim tables. Publishes domain events. | High consistency, low volume | Claimant tracking, handler "my claims" |
| `workload` | Team workload, performance, exposure. Owns its own projection tables, fed only by Kafka events. | Projection updates (async) | Manager dashboards, aggregate-heavy |
| `notifications` | Consumes decision/info-request events; "sends" to claimant (logged). | None | None |

**Why monolith, not microservices:** one team, 3 hours, and the core write path (state transition + audit + reserve) needs a single ACID transaction. Microservices would spend the time box on infra (multiple builds, DBs, service discovery) instead of domain logic. **Why still modular:** modules talk only via events, never via each other's tables, so `workload` and `notifications` could be extracted into separate services later with no code change to `claims`. That is the story for "why not X?".

## 3. Synchronous (REST) vs event-driven (Kafka)

**Rule:** anything a user waits for and needs an answer to (including a rejection like "illegal transition" or "already picked up") is REST. Anything that is a *side effect* of a state change and can tolerate seconds of lag is Kafka.

**REST (sync):**
- Claimant: report claim (returns claim number immediately), get claim + timeline, answer an info request.
- Handler: list unassigned queue, list my claims, pick up claim (409 if someone beat you), request info, set reserve, approve, reject, settle.
- Manager: team workload, performance, exposure (reads the projection).

**Kafka (async):** topic `claims.claim-events`, keyed by `claimId` (per-claim ordering guaranteed by partition), JSON payloads with an envelope (`eventId`, `eventType`, `claimId`, `occurredAt`, `payload`).
Events: `ClaimReported`, `ClaimAssigned`, `InformationRequested`, `InformationProvided`, `ReserveChanged`, `ClaimApproved`, `ClaimRejected`, `ClaimSettled`.
Consumers: `workload` (projection, idempotent on `eventId`), `notifications`.

**Read/write profile:** claim writes are low-volume and must be strongly consistent → normalised tables + optimistic locking. Handler queue reads must be accurate (you can't pick up a stale claim) → served directly from claim table with indexes on `(status, team_id, reported_at)` and `(assigned_handler_id, status)`. Manager aggregates are read-heavy and tolerate lag → pre-aggregated projection updated by Kafka, so dashboards never scan the claims table.

**Known risk:** publish-after-commit has a dual-write gap (DB commits, Kafka publish fails → event lost). Fix is a transactional outbox. See question 4.

## 4. Claims lifecycle / state machine

```mermaid
stateDiagram-v2
    [*] --> SUBMITTED: claimant reports
    SUBMITTED --> IN_REVIEW: handler picks up
    IN_REVIEW --> AWAITING_INFORMATION: handler requests info
    AWAITING_INFORMATION --> IN_REVIEW: claimant responds
    IN_REVIEW --> APPROVED: handler approves (reserve > 0 required)
    IN_REVIEW --> REJECTED: handler rejects (reason required)
    APPROVED --> SETTLED: handler records settlement amount
    REJECTED --> [*]
    SETTLED --> [*]
```

| From | To | Trigger | Who | Guards / side effects |
|------|----|---------|-----|----------------------|
| — | SUBMITTED | report | Claimant | Required fields valid; routed to team by market + LoB |
| SUBMITTED | IN_REVIEW | pick up | Handler (same team) | Unassigned; optimistic lock; sets assignee |
| IN_REVIEW | AWAITING_INFORMATION | request info | Assigned handler | Creates OPEN InformationRequest |
| AWAITING_INFORMATION | IN_REVIEW | respond | Claimant (owner) | Answers the open request |
| IN_REVIEW | APPROVED | approve | Assigned handler | Reserve set; reason recorded |
| IN_REVIEW | REJECTED | reject | Assigned handler | Reason mandatory; reserve → 0 |
| APPROVED | SETTLED | settle | Assigned handler | settledAmount > 0; reserve → 0 |

Every transition writes a `ClaimStatusHistory` row and emits an event. Transitions live in one place (an enum-based transition table on the Claim aggregate), not scattered across services, so illegal transitions → 409 and the table is unit-testable exhaustively. No state machine library (Spring Statemachine is overkill for 6 states).

## 5. Minimum viable slice

**Must (the core flow, built first):**
1. Report claim → SUBMITTED (REST).
2. Track claim: status + timeline + open info requests (REST).
3. Handler queue + pick up with concurrency protection.
4. Request info → claimant responds.
5. Set reserve, approve / reject, settle.
6. State machine + audit history, exhaustively unit-tested.
7. Events published to Kafka on every transition.

**Should (shows the event-driven design paying off):**
8. `workload` consumer → projection → team workload + outstanding exposure endpoint.
9. One end-to-end integration test (report → settle, asserting the projection).

**Could (only if time remains):**
10. Notifications consumer (log the "message" to the claimant).
11. Performance metrics (avg time-to-decision, claims closed per handler).
12. OpenAPI/Swagger UI for the demo.

## 6. Not building this sprint (and why)

| Not building | Why |
|---|---|
| Authentication/authorisation (OAuth, JWT) | Infra, not domain. Stub actor via headers; role checks still enforced in code. |
| Document/photo upload & storage | Needs blob storage; info requests are text-only. |
| Policy admin integration / coverage validation | No policy system; would be an external call. |
| Payments integration | Settlement records an amount; actual payout is another system. |
| Fraud scoring, triage automation, SLA timers/escalation | Valuable but each is a feature in itself. |
| Authority limits / manager approval above threshold | Good business rule, cut for time (first "more time" item). |
| Reassignment, withdraw, reopen, partial settlements | Extra transitions, low demo value. |
| Multi-currency conversion | Exposure reported per currency instead. |
| Market-specific regulatory rules, i18n | Unknown requirements. |
| Schema registry / Avro, DLQs, retries tuning | JSON + idempotent consumers is enough locally. |
| Separate services, k8s, CI/CD | Monolith decision (section 2). |
| Frontend | Out of scope per brief. |

## 7. Proposed defaults (need confirmation, not assumptions)

1. Actor identity via headers `X-Actor-Id` + `X-Actor-Role` (CLAIMANT/HANDLER/MANAGER).
2. Teams and staff are seeded; claimants are created on first report.
3. One claim = one policy, one incident, one currency.
4. One handler per claim; a claim belongs to one team, chosen by market + LoB.
5. Exposure = sum of `currentReserve` on claims not in SETTLED/REJECTED, grouped by market/LoB/team/currency.
6. Workload = count of claims per status per team/handler; performance = decisions per handler and avg reported→decided time.
7. Kafka runs locally via Docker Compose.
