# AI Working Journal

### AI Journal Entry – 2026-12-06 · Phase 1 (Architecture & Prioritisation)
**Asked:** Deliver Phase 1 only: entities, service boundaries, REST vs Kafka, state machine, MVP slice, not-building list and assumptions, grounded in the uploaded brief and guidelines.
**AI Suggested:** A modular monolith (claims, workload, notifications) whose modules talk only via events. REST for all user-facing commands and queries; Kafka `claims.claim-events` keyed by claimId for a workload/exposure projection and notifications. A 6-state lifecycle in an enum transition table, with optimistic locking on pick-up. Exposure via per-claim reserves. MVP = report → pick up → info request → reserve → approve/reject → settle, plus the projection. Flagged the manager/exposure gap and the "assume and proceed" conflict, and raised 10 questions.
**I accepted / challenged / overrode:** Accepted the overall shape (modular monolith, REST for user-facing calls, reserves for exposure, MVP slice, not-building list). Overrode two recommendations and changed the process rule (entries below).
**Reasoning:** _Not given in chat; Ali to add._

### AI Journal Entry – 2026-12-06 · Process rule
**Asked:** (AI asked) Stop on every ambiguity, or propose defaults and proceed? Guidelines tip 5 says "state your assumptions and proceed".
**AI Suggested:** Propose a default for small ambiguities and confirm in batches.
**I accepted / challenged / overrode:** Overrode my own original "do not make any assumptions" rule: assume and proceed.
**Reasoning:** _Not given in chat; Ali to add._

### AI Journal Entry – 2026-12-06 · Scope decisions taken as recommended
**Asked:** Q2, Q4, Q5, Q6, Q7, Q9 from Phase 1.
**AI Suggested:** Manager persona + exposure in MVP; publish to Kafka after commit (accept dual-write gap); stub actor via headers; free-text policy number; markets as a configurable list (offered as alternative to a fixed list); authority limits and withdraw out.
**I accepted / challenged / overrode:** Accepted all six.
**Reasoning:** _Not given in chat; Ali to add._

### AI Journal Entry – 2026-12-06 · Workload & exposure read model
**Asked:** Q3: Kafka-fed projection vs direct SQL for workload/exposure.
**AI Suggested:** Kafka-fed projection (gives Kafka a real job, CQRS-lite).
**I accepted / challenged / overrode:** Overrode: use direct SQL queries for this scope. Kafka now feeds notifications only.
**Reasoning:** _Not given in chat; Ali to add._

### AI Journal Entry – 2026-12-06 · Lifecycle: approval vs settlement
**Asked:** Q8: separate APPROVED and SETTLED states?
**AI Suggested:** Keep them separate (decision communicated, then payment recorded).
**I accepted / challenged / overrode:** Overrode: the decision settles the claim directly; no APPROVED state for now.
**Reasoning:** _Not given in chat; Ali to add._

### AI Journal Entry – 2026-12-06 · Delivery setup
**Asked:** Q10: where does the code live, and is Docker available?
**AI Suggested:** New private GitHub repo or a local folder; Docker needed for Kafka.
**I accepted / challenged / overrode:** Decided: run locally on Docker; push to a new repo on my GitHub account; series of meaningful commits.
**Reasoning:** _Not given in chat; Ali to add._

### AI Journal Entry – 2026-12-06 · Phase 2 (Implementation plan)
**Asked:** Concrete ordered plan for ~3h: structure, dependencies, DB + schema, endpoints, Kafka topics/events, testing approach.
**AI Suggested:** Java 21 + Spring Boot 3.5.16 (flagged: 3.x OSS support ended Jun 2026), Maven, PostgreSQL 16 + Flyway, Kafka KRaft via Docker Compose, Testcontainers. Packages common / reference / claims / workload / notifications. 14 REST endpoints across claimant, handler, manager. One topic `claims.claim-events` keyed by claimId, 7 event types, notifications as the only consumer. Unit tests on the transition table and aggregate guards; Testcontainers e2e + concurrent pick-up + exposure tests. 9 ordered steps with planned commit messages; cut order if short on time. Phase 3 runs with 3 checkpoints, commits authored as Ali with a Co-Authored-By: Claude trailer.
**I accepted / challenged / overrode:** Approved the plan ("I approved the design").
**Reasoning:** _Not given in chat; Ali to add._

### AI Journal Entry – 2026-12-06 · Challenge: why not microservices?
**Asked:** Why not one service per domain, for independence, resilience and avoiding cascading failure?
**AI Suggested:** Keep the modular monolith. Reasons: microservices add network hops where cascades start unless timeouts/circuit breakers are built; the claim state + audit + reserve change must be one ACID transaction (would need sagas); workload reads claims data directly per Q3(b), so a split would be a distributed monolith; 3h time box and one developer. Resilience where it matters is already via Kafka (notifications can fail without blocking claims); modules talk via events so they can be extracted later.
**I accepted / challenged / overrode:** Challenged the monolith choice; after a follow-up on circuit breakers (next entry), accepted the modular monolith.
**Reasoning:** _Not given in chat; Ali to add._

### AI Journal Entry – 2026-12-06 · Challenge: circuit breakers make microservices resilient
**Asked:** Circuit breakers stop cascading failure between microservices, so why not split?
**AI Suggested:** Agreed circuit breakers are the right tool once services exist, but they fail fast rather than make the call succeed (settle still unavailable without claims data), they add per-call breaker/timeout/fallback work a monolith doesn't need, and they don't address the single-transaction, shared-data or time-box reasons. Recommended keeping the modular monolith and naming Resilience4j as the extraction-time pattern in the write-up.
**I accepted / challenged / overrode:** Challenged, then accepted: keep the modular monolith; circuit breakers + service extraction go in the write-up as the scaling path.
**Reasoning:** Modular monolith for now; when we need to scale we will move to microservices and Kubernetes.

### AI Journal Entry – 2026-12-06 · Phase 3 start: repository
**Asked:** (AI asked) Create an empty private repo `chubb-claims-backend`; this AI session cannot create repos on my account.
**AI Suggested:** I create it on github.com/new; AI pushes the history.
**I accepted / challenged / overrode:** Created `alif2165/claims-backend` (different name from the plan; AI used it as-is).
**Reasoning:** _Not given in chat; Ali to add._

### AI Journal Entry – 2026-12-06 · Phase 3 checkpoint 1 (steps 0–3: scaffold, schema, domain)
**Asked:** Implement the approved plan step by step.
**AI Suggested:** Boot 3.5.16 scaffold + Compose (Postgres 16, KRaft Kafka) + multi-stage Dockerfile. Flyway schema with indexes per read path and `version` for optimistic locking. Human-readable seeded ids (`SG-MOTOR`, `sg-motor-handler-1`) so the demo can use them as headers. Claim aggregate as the only way to change state: enum transition table, a single `transitionTo` choke point that audits, guards for team / assigned handler / owner, reserve history, events registered via Spring Data `AbstractAggregateRoot`. 39 unit tests incl. exhaustive transition matrix. Hibernate schema validation caught `CHAR(3)` vs `String` for currency; changed to `VARCHAR(3)` (never deployed, so V1 was edited rather than adding V3).
**I accepted / challenged / overrode:** _Pending your review_
**Reasoning:** _Pending_

### AI Journal Entry – 2026-12-06 · Phase 3 checkpoint 2 (steps 4–5: REST APIs, Kafka, notifications)
**Asked:** Continue the plan: claimant + handler APIs, Kafka publishing, notifications consumer.
**AI Suggested:** Actor from headers via an argument resolver (swappable for JWT). RFC 7807 errors: 401/403/404/409/422; optimistic-lock conflicts → 409. Explicit command endpoints (`/assign`, `/settle`, `/reject`) instead of `PATCH status`. Claimants get 404 (not 403) on other people's claims and never see the reserve. Claim numbers `CLM-{market}-{year}-{seq}`. Events forwarded to Kafka with `@TransactionalEventListener(AFTER_COMMIT)`, key = claimId, acks=all + idempotent producer. Notifications listener reads the JSON envelope (not Java classes) so it is extractable, dedupes on eventId in memory, sends through a `NotificationSender` port (logging adapter). Verified end to end over HTTP and on the topic.
**I accepted / challenged / overrode:** _Pending your review_
**Reasoning:** _Pending_

### AI Journal Entry – 2026-12-06 · Phase 3 checkpoint 3 (steps 6–8: manager views, integration tests, docs)
**Asked:** Finish the plan: workload/performance/exposure, Testcontainers tests, docs and demo.
**AI Suggested:** Manager endpoints as plain SQL aggregates (per Q3b) with `groupBy` whitelisted to column names; managers limited to their own team for workload/performance, exposure portfolio-wide; exposure also counts open claims with no reserve yet ("liability we can't size"). A first run returned 500 because Postgres `avg()` returns numeric, not double; fixed with a cast and rounded to 2 dp. Testcontainers suite (Postgres + Kafka): full flow asserting the 7 events in order and the notification, concurrent pick-up (one 200, one 409), workload/exposure figures. 42 tests green. Swagger shows the identity headers. `scripts/demo.sh` walkthrough, README, `docs/ARCHITECTURE.md`. Compose stack verified running in Docker with a prebuilt jar; the Dockerfile's Maven build stage could not be run in the AI's sandbox (no network inside image builds) and needs a first run on my machine.
**I accepted / challenged / overrode:** _Pending your review_
**Reasoning:** _Pending_

### AI Journal Entry – 2026-12-06 · Local run: port clash, Postman, data checks
**Asked:** `docker compose up` failed because host port 5432 was already in use; fix it. Then a Postman collection for all APIs, and how to verify records in Postgres and Kafka. Also: stop pasting the journal into replies for now.
**AI Suggested:** Publish Postgres on host port 5433 by default and make all host ports overridable (`POSTGRES_HOST_PORT`, `KAFKA_HOST_PORT`, `APP_HOST_PORT`); the containers talk on the internal network so the app is unaffected; IDE default URL moved to 5433. Verified with another Postgres holding 5432. Postman v2.1 collection (35 requests: health, happy path, rejection path, error cases) with status tests and chained ids, run against the live app (35/35). `docs/VERIFY.md` with psql queries, GUI connection details, Kafka topic/consumer/lag commands and the NOTIFY log check, each command run against the live stack.
**I accepted / challenged / overrode:** _Pending your review_
**Reasoning:** _Pending_

### AI Journal Entry – 2026-12-06 · Database UI
**Asked:** Is there a way to view Postgres in a UI to see tables and records?
**AI Suggested:** Add Adminer to docker-compose (browser UI on :8081, no install), or connect DBeaver/TablePlus to localhost:5433. While testing, Adminer's default IPv6 bind failed in the AI's sandbox, so the AI bound it to 0.0.0.0 explicitly.
**I accepted / challenged / overrode:** _Pending your review_
**Reasoning:** _Pending_

### AI Journal Entry – 2026-12-06 · Seeing publisher and consumer logs
**Asked:** Where and how can I check the logs of the Kafka publisher and consumer?
**AI Suggested:** Found that successful publishes were only logged at DEBUG (invisible). Added INFO logs: `KAFKA PUBLISHED` (topic/partition/offset on broker ack), `KAFKA CONSUMED` (partition/offset), `KAFKA DUPLICATE skipped`; plus Kafka CLI commands for the topic, consumer-group lag and offsets.
**I accepted / challenged / overrode:** _Pending your review_
**Reasoning:** _Pending_

### AI Journal Entry – 2026-12-06 · Module names
**Asked:** Give proper names to the modules in ARCHITECTURE.md (service boundaries).
**AI Suggested:** Business names in the docs (Claims Management, Workload & Exposure Reporting, Claimant Notifications, Reference Data) with a responsibility/dependency table and a fixed diagram; Java package names left unchanged (renaming offered as a separate refactor).
**I accepted / challenged / overrode:** _Pending your review_
**Reasoning:** _Pending_

### AI Journal Entry – 2026-12-06 · Probing how the system works
**Asked:** When and where is Kafka used? Does creating a claim send an event? Where in the code are events sent? What does Postman request 8 do? What are 17 and 18 for? Is only open-claim liability counted?
**AI Suggested:** Explanations with file/line references: events registered on the aggregate, published after commit by `KafkaClaimEventPublisher` (line 55), consumed by `ClaimNotificationListener`; request 8 is a deliberate 409 (no settle while awaiting information); 17/18 are exposure by team and by line of business; exposure counts only open claims (settled = paid, rejected = owed nothing). Noted "paid/incurred" totals are not built.
**I accepted / challenged / overrode:** _Pending your review_
**Reasoning:** _Pending_

### AI Journal Entry – 2026-12-06 · Multi-region: one codebase, deployed per region
**Asked:** How are we handling multiple markets/regions? Then: I want generic code, but separate infrastructure for every region; the app gets a region property at startup (e.g. MY) and wherever we deploy, we set the region.
**AI Suggested:** (First explained the shared-deployment design and its gaps, incl. data residency.) Then implemented: required `CLAIMS_REGION` with a region→currency catalogue, startup fails if missing/unknown; report request no longer takes market/currency (stamped from the region); `StaffDirectory` rejects staff from other regions (403); claim lookups, "my claims" and exposure filtered to the region; `region` added to the Kafka envelope for a future group-level consumer; startup log + `/actuator/info`. Kept the V2 seed (all regions' teams in every DB) to avoid editing an applied migration; flagged region-parameterised seed as next step. Verified SG and MY deployments, 43 tests, Postman 35/35.
**I accepted / challenged / overrode:** Overrode the single shared deployment: one codebase, separate infrastructure per region, region set at startup.
**Reasoning:** _Ali to add._

### AI Journal Entry – 2026-12-06 · Sequence diagrams
**Asked:** Create a system sequence diagram of all the flows.
**AI Suggested:** `docs/SEQUENCE_DIAGRAMS.md`: an overview system sequence diagram (actors vs system as a black box) plus detailed diagrams per flow: report, queue + concurrent pick-up, information round trip, reserve, settle, reject, claimant tracking, manager views, refused action (rollback, no event), startup region check. All Mermaid blocks parse.
**I accepted / challenged / overrode:** _Pending your review_
**Reasoning:** _Pending_

### AI Journal Entry – 2026-12-06 · Timestamps in local time
**Asked:** Why is time stored incorrectly (`2026-12-06 12:03:34+00`)? Then: for now store it in the correct format.
**AI Suggested:** Explained the value was correct (12:03 UTC = 20:03 MYT) and that UTC storage is deliberate across six timezones. For the follow-up, kept `TIMESTAMPTZ` storage (absolute instant) and made each region's database display its local time: per-region timezone added to the `claims.regions` catalogue (validated at startup), and the app sets the database default timezone on startup, so Adminer/psql show `20:08+08` for SG. API stays ISO-8601 UTC. Did not switch to timezone-less `TIMESTAMP`, which would lose the instant.
**I accepted / challenged / overrode:** Asked for local time in the database "for now"; _review pending_.
**Reasoning:** _Ali to add._
