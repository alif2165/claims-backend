# Claims Backend

Backend for reporting, assessing and deciding motor and property claims across six APAC markets.
Java 21 · Spring Boot 3.5 · PostgreSQL 16 · Kafka (KRaft) · modular monolith.

- **Architecture, decisions and trade-offs:** [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)
- **AI working journal:** [docs/AI_JOURNAL.md](docs/AI_JOURNAL.md)
- Planning notes: [Phase 1](docs/phase1-architecture.md) · [Phase 2](docs/phase2-implementation-plan.md)

## Run it

Prerequisite: Docker (Desktop) running.

```bash
docker compose up --build
```

This starts Postgres, Kafka and the app. The first build downloads Maven dependencies inside the build image, so it takes a few minutes.

| What | Where |
|---|---|
| API | http://localhost:8080 |
| Swagger UI | http://localhost:8080/swagger-ui.html |
| Health | http://localhost:8080/actuator/health |
| Database UI (Adminer) | http://localhost:8081 (System **PostgreSQL**, Server `postgres`, user/password/database `claims`) |

Stop with `docker compose down` (add `-v` to wipe the database).

**Port clashes:** Postgres is published on host port **5433** (not 5432) so it doesn't collide with a local Postgres. If any port is taken, override it, e.g. `POSTGRES_HOST_PORT=5434 KAFKA_HOST_PORT=9093 APP_HOST_PORT=8090 ADMINER_HOST_PORT=8082 docker compose up --build`. Containers talk over the internal network, so this never affects the app.

### Demo

With the stack running (needs `curl` and `jq`):

```bash
./scripts/demo.sh
docker compose logs app | grep NOTIFY      # claimant notifications produced from Kafka events
```

It walks the core flow: claimant reports → handler picks up (and a second handler is refused) → reserve + information request → claimant answers → settle → claimant sees the decision → manager sees workload, performance and exposure.

### Postman and checking the data

- Postman collection: [`postman/claims-backend.postman_collection.json`](postman/claims-backend.postman_collection.json) (35 requests, run in order with the Collection Runner)
- How to inspect Postgres and Kafka: [docs/VERIFY.md](docs/VERIFY.md)

### Run the app from your IDE instead

```bash
docker compose up -d postgres kafka
./mvnw spring-boot:run          # connects to localhost:5433 and localhost:9092 by default
```

## Identity (stubbed)

Authentication is out of scope. Every call carries two headers, and role checks are enforced in the code:

| Role | `X-Actor-Role` | Example `X-Actor-Id` |
|---|---|---|
| Claimant | `CLAIMANT` | any id, e.g. `cust-001` (created on first report) |
| Handler | `HANDLER` | `sg-motor-handler-1`, `sg-motor-handler-2` |
| Manager | `MANAGER` | `sg-motor-manager` |

Seeded teams: one per market × line of business, ids like `SG-MOTOR`, `AU-PROPERTY`. Staff ids follow `<team-id lowercase>-handler-1|2` and `<team-id lowercase>-manager`. Markets are configured in `application.yml` (`claims.markets`); the current six codes are placeholders.

## API

| Who | Endpoint | Purpose |
|---|---|---|
| Claimant | `POST /api/claims` | Report an incident (routed to the team for its market + line of business) |
| Claimant | `GET /api/claims/mine` | My claims |
| Claimant / staff | `GET /api/claims/{id}` | Status, timeline, information requests, decision |
| Claimant | `POST /api/claims/{id}/information-requests/{reqId}/response` | Answer a request |
| Handler | `GET /api/handler/queue` | Unassigned claims for my team, oldest first (paged) |
| Handler | `GET /api/handler/claims` | My open claims |
| Handler | `POST /api/claims/{id}/assign` | Pick up a claim |
| Handler | `POST /api/claims/{id}/information-requests` | Ask the claimant for information |
| Handler | `PUT /api/claims/{id}/reserve` | Set the estimated liability |
| Handler | `POST /api/claims/{id}/settle` | Decision: settle with an amount |
| Handler | `POST /api/claims/{id}/reject` | Decision: reject with a reason |
| Manager | `GET /api/teams/{teamId}/workload` | Claims by status, unassigned, per-handler load |
| Manager | `GET /api/teams/{teamId}/performance?from&to` | Decisions and cycle times per handler |
| Manager | `GET /api/exposure?groupBy=market\|lineOfBusiness\|team` | Outstanding liability (sum of open reserves) |

Errors are RFC 7807 `application/problem+json`: 400 validation, 401 missing identity, 403 not allowed, 404 not found, 409 invalid state or concurrent update, 422 business rule.

Kafka: every state change is published to `claims.claim-events` (key = claim id).

## Tests

```bash
./mvnw test     # needs Docker: integration tests use Testcontainers
```

- `ClaimStatusTest`: every (from, to) status pair against the agreed lifecycle
- `ClaimTest`: aggregate rules (who may act, required reasons/amounts, reserve release, audit)
- `ClaimsIntegrationTest`: real Postgres + Kafka: full flow with events and notification, concurrent pick-up, workload and exposure

## Layout

```
src/main/java/com/chubb/apac/claims/
├── common/         identity headers, errors (problem+json), clock, OpenAPI
├── reference/      teams, staff, markets config
├── claims/         domain (aggregate + state machine), application services, REST API, events, persistence
├── workload/       manager read side: workload, performance, exposure (SQL)
└── notifications/  Kafka consumer → claimant messages
src/main/resources/db/migration/   Flyway schema + seed data
```
