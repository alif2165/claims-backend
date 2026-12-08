# AI Working Journal

Running log of what I asked the AI (Claude), what it suggested, and what I accepted, challenged or overrode.

## Starting prompt

The first prompt I gave the AI (Claude) on 2026-12-06, verbatim. It also defined this journal's format. The AI worked from it together with the uploaded brief (`V2_BackEnd_candidate_assessment_brief.docx`) and guidelines (`Assessment Guidelines & Expectations.docx`).

````text
You are a senior backend engineer helping me complete a time-boxed (2–3 hour target, 5 hour hard cap) take-home assessment for Chubb APAC.

### Context
Chubb APAC processes motor and property claims across six markets. Current process is fragmented (phone/email + spreadsheets). We need a backend that supports:

**Claimants**
- Report an incident
- Track their claim
- Provide additional information when requested
- Receive decisions

**Claims staff**
- Pick up incoming claims
- Review and assess claims
- Progress claims to settlement or rejection
- See their team’s workload and performance

Frontend is completely out of scope.  
Technology choice: **Java + Spring Boot** (my preferred stack).  
Platforms use both REST/HTTP and Kafka — I decide which to use where and must justify it.

The brief is deliberately underspecified. My job is to:
1. Decompose the problem
2. Decide service boundaries, data model, and core entities
3. Decide what is synchronous vs event-driven
4. Prioritise ruthlessly what to build in the time available
5. Produce a working local application + meaningful git history + AI working journal

### Your task right now
Act as my pair-programming partner and architecture co-pilot. Follow this exact process:

**Phase 1 – Architecture & Prioritisation (do this first)**
1. Propose the core domain entities and their relationships.
2. Recommend service boundaries (modular monolith preferred under time pressure vs multiple services) with clear reasoning.
3. Decide which operations should be REST/synchronous and which should be event-driven (Kafka / Spring Kafka).
4. Define the claims lifecycle / state machine (including valid transitions and who can trigger them).
5. Identify the absolute minimum viable slice that demonstrates the most important flows (claimant report → staff assessment → decision) while still showing good design.
6. Explicitly list what we will **not** build in this sprint and why.
7. State all assumptions clearly.

**Phase 2 – Implementation plan**
Propose a concrete, ordered implementation plan that fits inside ~3 hours of focused work, including:
- Project structure (preferably Spring Boot 3.x + Java 21)
- Key dependencies (Spring Web, Spring Data JPA, Spring Kafka, validation, etc.)
- Database choice and high-level schema (recommend H2 or PostgreSQL for local)
- Main REST endpoints + Kafka topics/events
- Testing approach (what to unit/integration test under time pressure)

**Phase 3 – Execution**
After I approve the plan, help me implement it step by step. For every significant piece of code or decision:
- Show the code
- Explain why
- Note any trade-offs

### Important Rules
- **Do not make any assumptions.** If anything is unclear or ambiguous, stop and ask me for clarification before proceeding.
- Prefer simplicity and clarity over completeness. We will not build everything.

### AI Working Journal (Mandatory)
Throughout the entire conversation, keep a running **AI Working Journal**.

For every meaningful interaction, append a new entry using this exact format:

### AI Journal Entry – [Date or Step]
**Asked:** What I asked you  
**AI Suggested:** What you proposed  
**I accepted / challenged / overrode:** What I decided  
**Reasoning:** Brief reason for my decision (can be short and informal)

**Journal Rules:**
- Log every significant decision, architecture choice, prioritisation, acceptance, challenge, or override.
- Keep the entries honest and concise — they do not need to be polished.
- Always show the full current journal at the end of your response (or when I ask for it).
- Do not invent decisions I did not make. Only log what actually happened.

Start now with Phase 1. Be opinionated but transparent about trade-offs.
````

## Entries

### AI Journal Entry – 2026-12-06 · Phase 1 (Architecture & Prioritisation)
**Asked:** Deliver Phase 1 only: entities, service boundaries, REST vs Kafka, state machine, MVP slice, not-building list and assumptions, grounded in the uploaded brief and guidelines.
**AI Suggested:** A modular monolith (claims, workload, notifications) whose modules talk only via events. REST for all user-facing commands and queries; Kafka `claims.claim-events` keyed by claimId for a workload/exposure projection and notifications. A 6-state lifecycle in an enum transition table, with optimistic locking on pick-up. Exposure via per-claim reserves. MVP = report → pick up → info request → reserve → approve/reject → settle, plus the projection. Flagged the manager/exposure gap and the "assume and proceed" conflict, and raised 10 questions.
**I accepted / challenged / overrode:** Accepted the overall shape (modular monolith, REST for user-facing calls, reserves for exposure, MVP slice, not-building list). Overrode two recommendations and changed the process rule (entries below).
**Reasoning:** the architecture looks fine to start, will change it next iterations 

### AI Journal Entry – 2026-12-06 · Process rule
**Asked:** (AI asked) Stop on every ambiguity, or propose defaults and proceed? Guidelines tip 5 says "state your assumptions and proceed".
**AI Suggested:** Propose a default for small ambiguities and confirm in batches.
**I accepted / challenged / overrode:** Overrode my own original "do not make any assumptions" rule: assume and proceed.
**Reasoning:** The guidelines say to state assumptions and proceed; stopping on every small things can exceed the deadline time.  

### AI Journal Entry – 2026-12-06 · Scope decisions taken as recommended
**Asked:** Q2, Q4, Q5, Q6, Q7, Q9 from Phase 1.
**AI Suggested:** Manager persona + exposure in MVP; publish to Kafka after commit (accept dual-write gap); stub actor via headers; free-text policy number; markets as a configurable list (offered as alternative to a fixed list); authority limits and withdraw out.
**I accepted / challenged / overrode:** Accepted all six.
**Reasoning:** Keep scope small and tight and things like auth will not be part of this scope.

### AI Journal Entry – 2026-12-06 · Workload & exposure read model
**Asked:** Q3: Kafka-fed projection vs direct SQL for workload/exposure.
**AI Suggested:** Kafka-fed projection (gives Kafka a real job, CQRS-lite).
**I accepted / challenged / overrode:** Overrode: use direct SQL queries for this scope Kafka should now feeds notifications only.
**Reasoning:** use sql for sync requests and kafka for async communication.

### AI Journal Entry – 2026-12-06 · Lifecycle: approval vs settlement
**Asked:** Q8: separate APPROVED and SETTLED states?
**AI Suggested:** Keep them separate (decision communicated, then payment recorded).
**I accepted / challenged / overrode:** Overrode: the decision settles the claim directly; no APPROVED state for now.
**Reasoning:** for now approved will not be there. Only settled will be there.  

### AI Journal Entry – 2026-12-06 · Delivery setup
**Asked:** Q10: where does the code live, and is Docker available?
**AI Suggested:** New private GitHub repo or a local folder; Docker needed for Kafka.
**I accepted / challenged / overrode:** Decided: run locally on Docker; push to a new repo on my GitHub account; series of meaningful commits.
**Reasoning:** Use git for code versioning and docker to run locally.   

### AI Journal Entry – 2026-12-06 · Phase 2 (Implementation plan)
**Asked:** Concrete ordered plan for ~3h: structure, dependencies, DB + schema, endpoints, Kafka topics/events, testing approach.
**AI Suggested:** Java 21 + Spring Boot 3.5.16 (flagged: 3.x OSS support ended Jun 2026), Maven, PostgreSQL 16 + Flyway, Kafka KRaft via Docker Compose, Testcontainers. Packages common / reference / claims / workload / notifications. 14 REST endpoints across claimant, handler, manager. One topic `claims.claim-events` keyed by claimId, 7 event types, notifications as the only consumer. Unit tests on the transition table and aggregate guards; Testcontainers e2e + concurrent pick-up + exposure tests. 9 ordered steps with planned commit messages; cut order if short on time. Phase 3 runs with 3 checkpoints, commits authored as Ali with a Co-Authored-By: Claude trailer.
**I accepted / challenged / overrode:** Approved the plan 
**Reasoning:** It fits the timeline.

### AI Journal Entry – 2026-12-06 · Challenge: why not microservices?
**Asked:** Why not one service per domain, for independence, resilience and avoiding cascading failure?
**AI Suggested:** Keep the modular monolith. Reasons: microservices add network hops where cascades start unless timeouts/circuit breakers are built; the claim state + audit + reserve change must be one ACID transaction (would need sagas); workload reads claims data directly per Q3(b), so a split would be a distributed monolith; 3h time box and one developer. Resilience where it matters is already via Kafka (notifications can fail without blocking claims); modules talk via events so they can be extracted later.
**I accepted / challenged / overrode:** Challenged the monolith choice; after a follow-up on circuit breakers (next entry), accepted the modular monolith.
**Reasoning:** For now we are opting monolith.Because on a local machine its hard to setup all services, kakfka, DB and redis. So thats why we opted monolith.  

### AI Journal Entry – 2026-12-06 · Challenge: circuit breakers make microservices resilient
**Asked:** Circuit breakers stop cascading failure between microservices, so why not split?
**AI Suggested:** Agreed circuit breakers are the right tool once services exist, but they fail fast rather than make the call succeed (settle still unavailable without claims data), they add per-call breaker/timeout/fallback work a monolith doesn't need, and they don't address the single-transaction, shared-data or time-box reasons. Recommended keeping the modular monolith and naming Resilience4j as the extraction-time pattern in the write-up.
**I accepted / challenged / overrode:** Challenged, then accepted: keep the modular monolith; circuit breakers + service extraction go in the write-up as the scaling path.
**Reasoning:** Modular  for now; but when we move to microservices then circuit breaker plays vital role to avoid cascading failure.

### AI Journal Entry – 2026-12-06 · Phase 3 start: repository
**Asked:** (AI asked) Create an empty private repo `chubb-claims-backend`; this AI session cannot create repos on my account.
**AI Suggested:** I create it on github.com/new; AI pushes the history.
**I accepted / challenged / overrode:** Created `alif2165/claims-backend` (different name from the plan; AI used it as-is).
**Reasoning:** prefer generic name 

### AI Journal Entry – 2026-12-06 · Phase 3 checkpoint 1 (steps 0–3: scaffold, schema, domain)
**Asked:** Implement the approved plan step by step.
**AI Suggested:** Boot 3.5.16 scaffold + Compose (Postgres 16, KRaft Kafka) + multi-stage Dockerfile. Flyway schema with indexes per read path and `version` for optimistic locking. Human-readable seeded ids (`SG-MOTOR`, `sg-motor-handler-1`) so the demo can use them as headers. Claim aggregate as the only way to change state: enum transition table, a single `transitionTo` choke point that audits, guards for team / assigned handler / owner, reserve history, events registered via Spring Data `AbstractAggregateRoot`. 39 unit tests incl. exhaustive transition matrix. Hibernate schema validation caught `CHAR(3)` vs `String` for currency; changed to `VARCHAR(3)` (never deployed, so V1 was edited rather than adding V3).
**I accepted / challenged / overrode:** Challenged some points of DB.
**Reasoning:** Suggested to use proper meaningful name for the table and column and unique keys should also be indexed .

### AI Journal Entry – 2026-12-06 · Phase 3 checkpoint 2 (steps 4–5: REST APIs, Kafka, notifications)
**Asked:** Continue the plan: claimant + handler APIs, Kafka publishing, notifications consumer.
**AI Suggested:** Actor from headers via an argument resolver (swappable for JWT). RFC 7807 errors: 401/403/404/409/422; optimistic-lock conflicts → 409. Explicit command endpoints (`/assign`, `/settle`, `/reject`) instead of `PATCH status`. Claimants get 404 (not 403) on other people's claims and never see the reserve. Claim numbers `CLM-{market}-{year}-{seq}`. Events forwarded to Kafka with `@TransactionalEventListener(AFTER_COMMIT)`, key = claimId, acks=all + idempotent producer. Notifications listener reads the JSON envelope (not Java classes) so it is extractable, dedupes on eventId in memory, sends through a `NotificationSender` port (logging adapter). Verified end to end over HTTP and on the topic.
**I accepted / challenged / overrode:** Accepted after review.
**Reasoning:** on every change of claim status a notification will be sent to user through kafka event.

### AI Journal Entry – 2026-12-06 · Phase 3 checkpoint 3 (steps 6–8: manager views, integration tests, docs)
**Asked:** Finish the plan: workload/performance/exposure, Testcontainers tests, docs and demo.
**AI Suggested:** Manager endpoints as plain SQL aggregates (per Q3b) with `groupBy` whitelisted to column names; managers limited to their own team for workload/performance, exposure portfolio-wide; exposure also counts open claims with no reserve yet ("liability we can't size"). A first run returned 500 because Postgres `avg()` returns numeric, not double; fixed with a cast and rounded to 2 dp. Testcontainers suite (Postgres + Kafka): full flow asserting the 7 events in order and the notification, concurrent pick-up (one 200, one 409), workload/exposure figures. 42 tests green. Swagger shows the identity headers. `scripts/demo.sh` walkthrough, README, `docs/ARCHITECTURE.md`. Compose stack verified running in Docker with a prebuilt jar; the Dockerfile's Maven build stage could not be run in the AI's sandbox (no network inside image builds) and needs a first run on my machine.
**I accepted / challenged / overrode:** Accepted 
**Reasoning:** At first maven libraries were not packaged in the java app so the clean rerun resolved it 

### AI Journal Entry – 2026-12-06 · Local run: port clash, Postman, data checks
**Asked:** `docker compose up` failed because host port 5432 was already in use; fix it. Then a Postman collection for all APIs, and how to verify records in Postgres and Kafka. Also: stop pasting the journal into replies for now.
**AI Suggested:** Publish Postgres on host port 5433 by default and make all host ports overridable (`POSTGRES_HOST_PORT`, `KAFKA_HOST_PORT`, `APP_HOST_PORT`); the containers talk on the internal network so the app is unaffected; IDE default URL moved to 5433. Verified with another Postgres holding 5432. Postman v2.1 collection (35 requests: health, happy path, rejection path, error cases) with status tests and chained ids, run against the live app (35/35). `docs/VERIFY.md` with psql queries, GUI connection details, Kafka topic/consumer/lag commands and the NOTIFY log check, each command run against the live stack.
**I accepted / challenged / overrode:** overrode  and asked to change the port because another app was running on 5432.
**Reasoning:** because another app was running on port 5432. So asked to fixed it by changing other port.

### AI Journal Entry – 2026-12-06 · Database UI
**Asked:** Is there a way to view Postgres in a UI to see tables and records?
**AI Suggested:** Add Adminer to docker-compose (browser UI on :8081, no install), or connect DBeaver/TablePlus to localhost:5433. While testing, Adminer's default IPv6 bind failed in the AI's sandbox, so the AI bound it to 0.0.0.0 explicitly.
**I accepted / challenged / overrode:** Accepted but asked it should support sql features like can see table structure and records.
**Reasoning:** To validate end to end it is require to see the records in DB by using UI tool adminer.

### AI Journal Entry – 2026-12-06 · Seeing publisher and consumer logs
**Asked:** Where and how can I check the logs of the Kafka publisher and consumer?
**AI Suggested:** Found that successful publishes were only logged at DEBUG (invisible). Added INFO logs: `KAFKA PUBLISHED` (topic/partition/offset on broker ack), `KAFKA CONSUMED` (partition/offset), `KAFKA DUPLICATE skipped`; plus Kafka CLI commands for the topic, consumer-group lag and offsets.
**I accepted / challenged / overrode:** overrode , asked to give proper commands so publisher and consumer logs are visible
**Reasoning:** wanted to validate the publisher and consumer side flows.

### AI Journal Entry – 2026-12-06 · Module names
**Asked:** Give proper names to the modules in ARCHITECTURE.md (service boundaries).
**AI Suggested:** Business names in the docs (Claims Management, Workload & Exposure Reporting, Claimant Notifications, Reference Data) with a responsibility/dependency table and a fixed diagram; Java package names left unchanged (renaming offered as a separate refactor).
**I accepted / challenged / overrode:** overrode , suggested proper meaningful module name.
**Reasoning:** meaningful module name will distignuish each and every module functionality.

### AI Journal Entry – 2026-12-06 · Probing how the system works
**Asked:** When and where is Kafka used? Does creating a claim send an event? Where in the code are events sent?  Is only open-claim liability counted?
**AI Suggested:** Explanations with file/line references: events registered on the aggregate, published after commit by `KafkaClaimEventPublisher` (line 55), consumed by `ClaimNotificationListener`; ; exposure counts only open claims (settled = paid, rejected = owed nothing). Noted "paid/incurred" totals are not built.
**I accepted / challenged / overrode:** challenged, to throw produce kafka events only on the change of status or the creation of claim.
**Reasoning:** When a claim is created then the notification will be sent to the customer and same like whenever status changes of the claim then notification will also be sent. Means it will land on notification module.
Other than it triggers on claim reserve and reassign

### AI Journal Entry – 2026-12-06 · Multi-region: one codebase, deployed per region
**Asked:** How are we handling multiple markets/regions? Then: I want generic code, but separate infrastructure for every region; the app gets a region property at startup (e.g. MY) and wherever we deploy, we set the region.
**AI Suggested:** (First explained the shared-deployment design and its gaps, incl. data residency.) Then implemented: required `CLAIMS_REGION` with a region→currency catalogue, startup fails if missing/unknown; report request no longer takes market/currency (stamped from the region); `StaffDirectory` rejects staff from other regions (403); claim lookups, "my claims" and exposure filtered to the region; `region` added to the Kafka envelope for a future group-level consumer; startup log + `/actuator/info`. Kept the V2 seed (all regions' teams in every DB) to avoid editing an applied migration; flagged region-parameterised seed as next step. Verified SG and MY deployments, 43 tests, Postman 35/35.
**I accepted / challenged / overrode:** Overrode the single shared deployment: one codebase, separate infrastructure per region, region set at startup.
**Reasoning:** One codebase keeps maintenance simple but infra of every region should be kept separate and will be independent.  

### AI Journal Entry – 2026-12-06 · Sequence diagrams
**Asked:** Create a system sequence diagram of all the flows.
**AI Suggested:** `docs/SEQUENCE_DIAGRAMS.md`: an overview system sequence diagram (actors vs system as a black box) plus detailed diagrams per flow: report, queue + concurrent pick-up, information round trip, reserve, settle, reject, claimant tracking, manager views, refused action (rollback, no event), startup region check. All Mermaid blocks parse.
**I accepted / challenged / overrode:** Accepted after review 
**Reasoning:** The Sequence diagram flows matches the functionality.

### AI Journal Entry – 2026-12-06 · Timestamps in local time
**Asked:** Why is time stored incorrectly (`2026-12-06 12:03:34+00`)? Then: for now store it in the correct format.
**AI Suggested:** Explained the value was correct (12:03 UTC = 20:03 MYT) and that UTC storage is deliberate across six timezones. For the follow-up, kept `TIMESTAMPTZ` storage (absolute instant) and made each region's database display its local time: per-region timezone added to the `claims.regions` catalogue (validated at startup), and the app sets the database default timezone on startup, so Adminer/psql show `20:08+08` for SG. API stays ISO-8601 UTC. Did not switch to timezone-less `TIMESTAMP`, which would lose the instant.
**I accepted / challenged / overrode:** Asked for local time in the database; accepted keeping UTC (`TIMESTAMPTZ`) storage with local-time display rather than storing timezone-less local time.
**Reasoning:** Ops and support read the database in local time. It will have better clarity  

### AI Journal Entry – 2026-12-08 · Policy & coverage decide settle or reject
**Asked:** "In our architecture there is no policy or coverage functionality. I think there should be some policy entity and based on that claim should be settle or reject." Followed up with what a peril is, what the policy entity looks like, how `policy` and `policy_coverage` relate, example data, and what the excess column means.
**AI Suggested:** A new Policy & Coverage module: `policy` (holder, region, line of business, status, period, currency) with `policy_coverage` (one row per peril, limit + excess, unique on policy + peril). At report: hard checks give 422 (unknown policy, other region, not the holder, peril doesn't fit the line of business); softer issues (cancelled, outside period, peril not covered) are recorded on the claim as a coverage snapshot. Three options for the decision: handler decides and the system enforces (recommended), auto-reject uncovered claims, or document only. While explaining the excess, corrected its own earlier "cap at limit minus excess" to the standard rule, payout = min(assessed loss − excess, limit), with the handler entering the assessed loss and a loss within the excess not payable.
**I accepted / challenged / overrode:** Overrode my earlier "policy number is free text" decision. Extended the design: added THEFT and ACCIDENTAL_DAMAGE to motor (the AI then merged its OWN_DAMAGE into ACCIDENTAL_DAMAGE to avoid two rows matching one crash). Accepted "handler decides, system enforces" and the assessed-loss payout rule ("ok lets proceed with this design").
**Reasoning:** Whether a claim is settled or rejected should be based on the policy, not free text .

### AI Journal Entry – 2026-12-08 · Build of policy & coverage
**Asked:** Implement the approved design.
**AI Suggested:** V3 migration (policy tables, nullable claim columns so existing claims survive, seed policies: SG demo set for `cust-postman` covering each outcome, plus one motor and one property policy in every other region); `policy` package (`Policy.checkCoverage`, `PolicyService`, `GET /api/policies/mine`); report takes `peril` and no longer `lineOfBusiness` (the policy decides it); settle takes `assessedLoss`; reject takes a `reasonCode` that must match the coverage check (`OTHER` needs a note); events carry peril, verdict, assessed loss, excess and reason code. Verified: 54 tests green; V3 applied on a database with an old claim (that claim can be rejected but not settled); every scenario live on Docker; Postman 55 requests, 81 checks passing; demo script updated.
**I accepted / challenged / overrode:** Asked not to rebuild the submission ZIPs, and to update the architecture doc and all diagrams at the end.
**Reasoning:** Once everyhting is completed and tested then should go for the doc

### AI Journal Entry – 2026-12-08 · Process: when to commit docs and the journal
**Asked:** Don't rebuild the submission ZIPs. Update the architecture doc and all diagrams at the end; later, commit the updated architecture and other docs, but don't commit the AI journal until the end.
**AI Suggested:** Held the doc drafts, then committed ARCHITECTURE, SEQUENCE_DIAGRAMS and VERIFY when asked. Flagged that two journal entries (policy & coverage design and build) had already been pushed before the "don't commit the journal" instruction.
**I accepted / challenged / overrode:** Set the order: code and docs first, journal at the end; ZIPs untouched. Later: leave the two already-pushed entries as they are; log explanatory questions too, not only decisions; then put all pending entries into the journal for my review before committing.
**Reasoning:** want to review the full journal myself before it goes in the repo  

### AI Journal Entry – 2026-12-08 · Backend finds the policy
**Asked:** Why does a customer need to submit the policy number when reporting a claim? Then: once the claim is submitted, the backend should find whether the customer has a policy, based on the customer id, line of business and peril.
**AI Suggested:** Explained why the claim must be tied to one policy (it decides coverage, limit and excess; a customer can hold several), that a frontend could show a pick list from `GET /api/policies/mine`, and two alternatives (match by vehicle/address, or optional with the handler linking later); recommended keeping the number. After my instruction, implemented the lookup: the report takes line of business + peril + date; the backend picks the claimant's policy of that line that covers the incident (the incident date separates a lapsed policy from the current one); several covering → 422 asking for the optional `policyNumber`; none covering → the closest match (fewest issues, then most recent start) is recorded as NOT_COVERED; no policy of that line → 422. 57 tests green; Postman 57 requests, 88 checks passing.
**I accepted / challenged / overrode:** Overrode the recommendation to keep the policy number: the backend finds the policy from customer id, line of business and peril.
**Reasoning:** customer usually dont know their policy number. backend already has customer id, line of business and peril so it can find the policy itself  

### AI Journal Entry – 2026-12-08 · Review points 2–8
**Asked:** Incorporate the review findings and explain how: (1) no policy/coverage entity, (2) a claim can't be rejected while awaiting information, (3) no reassign or withdraw, (4) `GET /handler/claims` isn't paged, (5) any staff member can view any claim, (6) no CORS configuration, (7) no controller-level tests for validation and error mapping, (8) no tests for the listener's dedupe path or the manager views' authorisation.
**AI Suggested:** A plan per point: (1) already built; (2) allow AWAITING_INFORMATION → REJECTED and cancel open information requests (settle stays blocked until the claimant answers); (3) manager-only reassign within the team, claimant withdraw from any open status into a new terminal WITHDRAWN status that releases the reserve and notifies the claimant (V4/V5 migrations); (4) page `/api/handler/claims` like the queue; (5) staff only see their own team's claims, 403 otherwise; (6) CORS on `/api/**` from `CLAIMS_CORS_ALLOWED_ORIGINS`; (7) `@WebMvcTest` slices for the three controllers plus a CORS test; (8) listener unit tests (duplicate, unreadable and id-less messages) and manager authorisation integration tests. Asked whether uncovered claims should also be blocked at submission. Built and pushed as separate commits; 102 tests green, Postman 70 requests passing; README, ARCHITECTURE, sequence diagrams (new reassign and withdraw flows) updated.
**I accepted / challenged / overrode:** Accepted but did not choose to block uncovered claims at submission, so they are still recorded as NOT_COVERED for the handler to reject.
**Reasoning:** A real claims system needs them: stuck claims, withdraw, paging, team access, CORS and proper tests  

### AI Journal Entry – 2026-12-08 · Redis policy cache (cache-aside)
**Asked:** Why are we fetching policies from the DB every time? Policies don't change frequently, so store them in a cache; if a policy isn't in the cache, fetch it from the DB. Use the cache-aside pattern, with Redis.
**AI Suggested:** An explicit `PolicyCache` (rather than Spring `@Cacheable`): one Redis entry per customer per region (`claims:<region>:policies:holder:<customerId>`) holding all their policies as `PolicySnapshot` JSON; hit → no DB call; miss → load from Postgres and cache with a TTL (`CLAIMS_POLICY_CACHE_TTL`, default 30 min); `evict(customerId)` as the hook for policy changes; Redis down → read Postgres and carry on; a given `policyNumber` looked up among the claimant's own policies only. While building: customers with no policy aren't cached, no write-back when Redis is down (so a request waits for one timeout, not two), and Redis is left out of `/actuator/health` so a cache outage can't get the app restarted. 110 tests green; Postman 70 requests passing; verified live that the API keeps working with Redis stopped.
**I accepted / challenged / overrode:** Asked for the cache and the pattern (cache-aside, Redis); accepted the plan ("Build as planned").
**Reasoning:** Policies rarely change so reading them from the DB on every request is unnecessary.

### AI Journal Entry – 2026-12-08 · Redis in the health check
**Asked:** Why is Redis not part of the health check? Its presence ensures an efficient flow and reduces DB calls.
**AI Suggested:** Explained that orchestrators and load balancers act on health, so Redis turning health DOWN would pull every instance out over a cache outage although the app still works from Postgres. Offered: Redis visible in `/actuator/health` with the liveness/readiness probes excluding it (recommended); a custom DEGRADED status that keeps health UP; Redis required (health DOWN); or no change. Built the chosen option: `show-components: always`, probes enabled, readiness = readinessState + db, liveness = livenessState. Verified live: with Redis stopped, `/actuator/health` is DOWN (503) with `redis: DOWN`, readiness and liveness stay UP, the API keeps serving. 111 tests green.
**I accepted / challenged / overrode:** Challenged leaving Redis out of the health check; chose "Visible, probes ignore it".
**Reasoning:** Redis's presence ensures an efficient flow and reduces DB calls, so its state should be visible.

### AI Journal Entry – 2026-12-08 · Package convention per module
**Asked:** Service classes are in an `application` folder: rename it to services in the claims module, rename `api` to controller, put repository classes in a repository folder, and put config and properties in a configuration folder in every module. All other modules should follow this convention.
**AI Suggested:** Applied it to every module with lowercase singular package names: `controller`, `service`, `repository`, `configuration`, plus `domain` for entities (claims already had one). Assumptions flagged for review: `service` (singular, to match `controller` and `repository`) instead of `services`; request/response records in a new `dto` package, because services return them too; the Kafka consumer in `notifications.listener`; tests moved to mirror the main packages, with the policy-choice tests split into `PolicyServiceTest`. No behaviour change: 111 tests green, Postman 107 assertions passing.
**I accepted / challenged / overrode:** Set the convention (Ali's instruction).
**Reasoning:** shoudl follow a standard layered structure.  

### AI Journal Entry – 2026-12-08 · Seeing Redis records and logs
**Asked:** How can I see the records in Redis, and how do I check Redis logs?
**AI Suggested:** `redis-cli` inside the container: `--scan --pattern 'claims:*'` to list keys (one per customer), `GET` for the cached JSON, `TTL` for seconds left, `DEL` to force a reload; `docker compose logs -f redis` for the server log (startup, saves, connections only); `redis-cli MONITOR` to watch every command live (debugging only); the app's `POLICY CACHE` HIT/MISS log lines. Offered to add RedisInsight to docker-compose as a UI.
**I accepted / challenged / overrode:** No decision; question only. RedisInsight not taken up.
**Reasoning:**  Its a question and i got the valid answer
