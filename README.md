# Claims Backend

Backend for reporting, assessing and deciding motor and property claims across six APAC regions.
One codebase, **deployed once per region**: each deployment sets `CLAIMS_REGION` (e.g. `SG`, `MY`) and has its own database, Kafka and Redis.
Java 21 · Spring Boot 3.5 · PostgreSQL 16 · Kafka (KRaft) · Redis 7 (policy cache) · modular monolith.

- **Architecture, decisions and trade-offs:** [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)
- **Sequence diagrams of every flow:** [docs/SEQUENCE_DIAGRAMS.md](docs/SEQUENCE_DIAGRAMS.md)
- **AI working journal:** [docs/AI_JOURNAL.md](docs/AI_JOURNAL.md)
- Planning notes: [Phase 1](docs/phase1-architecture.md) · [Phase 2](docs/phase2-implementation-plan.md)

## Run it

Prerequisite: Docker (Desktop) running.

```bash
docker compose up --build
```

This starts Postgres, Kafka, Redis and the app as the **SG** region (the default). For another region:
`CLAIMS_REGION=MY docker compose up --build`. The app logs `CLAIMS REGION=SG currency=SGD` on startup, and `GET /actuator/info` returns the region.

The first build downloads Maven dependencies inside the build image, so it takes a few minutes.

| What | Where |
|---|---|
| API | http://localhost:8080 |
| Swagger UI | http://localhost:8080/swagger-ui.html |
| Health | http://localhost:8080/actuator/health (every component, incl. Redis); probes for orchestrators: `/actuator/health/liveness`, `/actuator/health/readiness` (Redis excluded) |
| Database UI (Adminer) | http://localhost:8081 (System **PostgreSQL**, Server `postgres`, user/password/database `claims`) |

Stop with `docker compose down` (add `-v` to wipe the database).

**Port clashes:** Postgres is published on host port **5433** (not 5432) so it doesn't collide with a local Postgres. If any port is taken, override it, e.g. `POSTGRES_HOST_PORT=5434 KAFKA_HOST_PORT=9093 REDIS_HOST_PORT=6380 APP_HOST_PORT=8090 ADMINER_HOST_PORT=8082 docker compose up --build`. Containers talk over the internal network, so this never affects the app.

### Demo

With the stack running (needs `curl` and `jq`):

```bash
./scripts/demo.sh
docker compose logs app | grep NOTIFY      # claimant notifications produced from Kafka events
```

It walks the core flow: claimant reports → handler picks up (and a second handler is refused) → reserve + information request → claimant answers → settle → claimant sees the decision → manager sees workload, performance and exposure.

### Postman and checking the data

- Postman collection: [`postman/claims-backend.postman_collection.json`](postman/claims-backend.postman_collection.json) (70 requests, run in order with the Collection Runner)
- How to inspect Postgres, Kafka and the Redis cache: [docs/VERIFY.md](docs/VERIFY.md)

### Run the app from your IDE instead

```bash
docker compose up -d postgres kafka redis
CLAIMS_REGION=SG ./mvnw spring-boot:run   # region is required; connects to localhost:5433, :9092 and :6379
```

## Identity (stubbed)

Authentication is out of scope. Every call carries two headers, and role checks are enforced in the code:

| Role | `X-Actor-Role` | Example `X-Actor-Id` |
|---|---|---|
| Claimant | `CLAIMANT` | any id, e.g. `cust-001` (created on first report) |
| Handler | `HANDLER` | `sg-motor-handler-1`, `sg-motor-handler-2` |
| Manager | `MANAGER` | `sg-motor-manager` |

Seeded teams: one per region × line of business, ids like `SG-MOTOR`, `SG-PROPERTY`. Staff ids follow `<team-id lowercase>-handler-1|2` and `<team-id lowercase>-manager`. Staff can only use the deployment of their own region (`hk-motor-handler-1` gets 403 on an SG deployment). Supported regions, with their currency and local timezone, are in `application.yml` (`claims.regions`); the six codes are placeholders. The database shows times in the region's local timezone (e.g. `+08` for SG); the API returns UTC.

## API

| Who | Endpoint | Purpose |
|---|---|---|
| Claimant | `GET /api/policies/mine` | My policies in this region and the perils each covers (limit, excess) |
| Claimant | `POST /api/claims` | Report an incident: line of business, peril, date, description. The backend finds the claimant's policy (optional `policyNumber` only to choose between several) and flags the claim COVERED or NOT_COVERED; 422 if they have no policy of that line |
| Claimant | `GET /api/claims/mine` | My claims |
| Claimant / staff | `GET /api/claims/{id}` | Status, timeline, information requests, decision. Claimants: own claims only; staff: own team's claims only |
| Claimant | `POST /api/claims/{id}/information-requests/{reqId}/response` | Answer a request |
| Claimant | `POST /api/claims/{id}/withdraw` | Withdraw an open claim (status WITHDRAWN, reserve released) |
| Handler | `GET /api/handler/queue` | Unassigned claims for my team, oldest first (paged) |
| Handler | `GET /api/handler/claims` | My open claims, oldest first (paged) |
| Handler | `POST /api/claims/{id}/assign` | Pick up a claim |
| Handler | `POST /api/claims/{id}/information-requests` | Ask the claimant for information |
| Handler | `PUT /api/claims/{id}/reserve` | Set the estimated liability |
| Handler | `POST /api/claims/{id}/settle` | Decision: settle with the assessed loss; payout = min(loss − excess, limit). 422 if not covered or within the excess |
| Handler | `POST /api/claims/{id}/reject` | Decision: reject with a reason code (coverage codes must match the coverage check); also allowed while awaiting information |
| Manager | `POST /api/claims/{id}/reassign` | Move a claim to another handler in the team (e.g. the current one is away) |
| Manager | `GET /api/teams/{teamId}/workload` | Claims by status, unassigned, per-handler load |
| Manager | `GET /api/teams/{teamId}/performance?from&to` | Decisions and cycle times per handler |
| Manager | `GET /api/exposure?groupBy=lineOfBusiness\|team\|market` | Outstanding liability in this region (sum of open reserves) |

Errors are RFC 7807 `application/problem+json`: 400 validation, 401 missing identity, 403 not allowed, 404 not found, 409 invalid state or concurrent update, 422 business rule.

Kafka: every state change is published to `claims.claim-events` (key = claim id).

Policy cache (cache-aside, Redis): a customer's policies are read from Redis (`claims:<region>:policies:holder:<customerId>`); on a miss they come from Postgres and are cached for `CLAIMS_POLICY_CACHE_TTL` (default `30m`). The logs show `POLICY CACHE HIT` / `MISS`. If Redis is down the app reads Postgres and carries on: `/actuator/health` shows Redis DOWN for monitoring, while the liveness and readiness probes leave Redis out, so a cache outage never restarts or drains the app.

CORS: browser front ends on the origins in `CLAIMS_CORS_ALLOWED_ORIGINS` (default `http://localhost:3000,http://localhost:5173`) may call `/api/**`, including the `X-Actor-*` headers.

## Tests

```bash
./mvnw test     # needs Docker: integration tests use Testcontainers
```

- `ClaimStatusTest`: every (from, to) status pair against the agreed lifecycle
- `ClaimTest`: aggregate rules (who may act, payout from the policy, reason codes, reserve release, audit)
- `PolicyTest`: coverage rules (cancelled, outside the period, peril not covered, lapsed but in period) and which policy a claim falls under (incident date, closest match, ambiguity)
- `PolicyCacheTest`: cache-aside: hit skips Postgres, miss loads and caches with the TTL, Redis down or a bad entry falls back to Postgres, customers without policies aren't cached
- `ClaimNotificationListenerTest`: a redelivered event notifies once; unreadable messages are skipped
- `ClaimantControllerTest`, `HandlerControllerTest`, `WorkloadControllerTest`, `CorsTest`: web layer only: validation (400), identity (401), error mapping (403/404/409/422) as problem+json, CORS
- `ClaimsIntegrationTest`: real Postgres + Kafka + Redis: full flow with events and notification, concurrent pick-up, workload and exposure, coverage, reassign and withdraw, team-only views, manager authorisation, policies served from the Redis cache

## Layout

Every module uses the same sub-packages (only the ones it needs):

| Sub-package | Holds |
|---|---|
| `controller` | REST controllers |
| `dto` | request and response records |
| `service` | application services (use cases, queries, the policy cache) |
| `repository` | Spring Data repositories |
| `domain` | entities, aggregates, enums, domain rules |
| `configuration` | `@Configuration` classes and `@ConfigurationProperties` |
| `events` / `listener` | Kafka publisher and event types / Kafka consumer |

```
src/main/java/com/chubb/apac/claims/
├── common/         configuration (clock, OpenAPI, CORS), error (problem+json), identity headers
├── reference/      configuration (CLAIMS_REGION, regions), domain (teams, staff), repository, service (StaffDirectory)
├── policy/         controller, service (lookup + Redis cache), repository, domain (policy, coverage rules)
├── claims/         controller, dto, service, repository, domain (aggregate + state machine), events, configuration (topic)
├── workload/       controller, dto, service (manager views: workload, performance, exposure via SQL)
└── notifications/  listener (Kafka consumer), service (claimant messages)
src/main/resources/db/migration/   Flyway schema + seed data
```
