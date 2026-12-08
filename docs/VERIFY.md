# Verifying data in Postgres, Kafka and Redis

Run these from the repo folder while `docker compose up` is running. They use the tools inside the containers, so nothing needs installing.

## Postman

Import `postman/claims-backend.postman_collection.json` into Postman, then run it top to bottom with the **Collection Runner**. Each request checks its own status code, and ids (`claimId`, `requestId`, ...) are captured into collection variables automatically. Change `baseUrl` in the collection's Variables tab if you moved the app port.

Folders: **0. Health** · **1. Happy path** (report → pick up → reserve → info request → answer → settle, with the two expected 409s) · **2. Rejection path** · **3. Error cases** (401, 400, 403, 404, 409, 422).

## Postgres

**Browser UI (no install):** open http://localhost:8081 (Adminer, started by docker compose) and log in with
System **PostgreSQL**, Server `postgres`, Username `claims`, Password `claims`, Database `claims`.
Click a table (e.g. `claim`) and **Select data** to browse rows, or use **SQL command** to run the queries below.

Or open a SQL shell:

```bash
docker compose exec postgres psql -U claims -d claims
```

Or connect a GUI (DBeaver, pgAdmin, IntelliJ): host `localhost`, port `5433`, database `claims`, user `claims`, password `claims`.

Times show in the region's local time (e.g. `2026-12-06 20:08:47+08` for SG), because the app sets the database's
default timezone on startup. The stored value is an absolute instant, so it is the same moment as `12:08:47+00`;
the API returns it in UTC (`2026-12-06T12:08:47Z`).

Useful queries:

```sql
-- Latest claims
SELECT claim_number, status, market, line_of_business AS lob, peril, coverage_verdict AS coverage,
       assigned_handler_id AS handler, current_reserve AS reserve, settled_amount AS settled, reported_at
FROM claim ORDER BY reported_at DESC LIMIT 10;

-- Audit trail for one claim (replace the claim number)
SELECT h.occurred_at, h.from_status, h.to_status, h.actor_role, h.actor_id, h.note
FROM claim_status_history h JOIN claim c ON c.id = h.claim_id
WHERE c.claim_number = 'CLM-SG-2026-000001'
ORDER BY h.occurred_at;

-- Information requests and answers (status OPEN, ANSWERED, or CANCELLED when the claim was rejected or withdrawn)
SELECT c.claim_number, r.status, r.question, r.response, r.requested_at, r.answered_at
FROM information_request r JOIN claim c ON c.id = r.claim_id ORDER BY r.requested_at DESC;

-- Reserve history (how exposure changed)
SELECT c.claim_number, m.previous_amount, m.new_amount, m.set_by, m.reason, m.occurred_at
FROM reserve_movement m JOIN claim c ON c.id = m.claim_id ORDER BY m.occurred_at DESC;

-- Outstanding exposure: should match GET /api/exposure?groupBy=market
SELECT market, currency, count(*) AS open_claims, sum(current_reserve) AS outstanding
FROM claim WHERE status IN ('SUBMITTED', 'IN_REVIEW', 'AWAITING_INFORMATION')
GROUP BY market, currency;

-- Policies and what each covers (seeded for cust-postman)
SELECT p.policy_number, p.status, p.effective_from, p.effective_to, pc.peril, pc.coverage_limit, pc.excess
FROM policy p JOIN policy_coverage pc ON pc.policy_id = p.id
WHERE p.market = 'SG' ORDER BY p.policy_number, pc.peril;

-- Coverage check and decision per claim: payout = min(assessed_loss - excess, limit)
SELECT claim_number, policy_number, peril, coverage_verdict, coverage_issues, coverage_limit, coverage_excess,
       assessed_loss, settled_amount, decision_code, status
FROM claim ORDER BY reported_at DESC LIMIT 10;

-- Seeded reference data and applied migrations
SELECT * FROM team ORDER BY id;
SELECT id, role, team_id FROM staff_member ORDER BY team_id, role;
SELECT version, description, success FROM flyway_schema_history;
```

One-liner without opening a shell:

```bash
docker compose exec postgres psql -U claims -d claims -c "SELECT claim_number, status FROM claim ORDER BY reported_at DESC LIMIT 5;"
```

## Kafka

Inside the container the broker is `kafka:29092`.

```bash
# Topic exists with 3 partitions
docker compose exec kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:29092 \
  --describe --topic claims.claim-events

# Read every event from the beginning, with partition and key (= claim id). Ctrl+C to stop.
docker compose exec kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server kafka:29092 \
  --topic claims.claim-events --from-beginning \
  --property print.partition=true --property print.key=true --property key.separator=" | "

# Only the events for one claim (replace the claim number); shows they arrive in order
docker compose exec kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server kafka:29092 \
  --topic claims.claim-events --from-beginning --timeout-ms 5000 2>/dev/null \
  | grep 'CLM-SG-2026-000001'

# Is the notifications consumer keeping up? LAG should be 0
docker compose exec kafka /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server kafka:29092 \
  --describe --group notifications
```

What to look for: each claim's events share one key, so they sit on one partition in order (`ClaimReported` → `ClaimAssigned` → ... → `ClaimSettled`/`ClaimRejected`).

## Application logs: publisher and consumer

```bash
docker compose logs -f app | grep -E "KAFKA|NOTIFY"
```

For each claim action you should see, in order:

```
KAFKA PUBLISHED event=ClaimReported claim=CLM-SG-2026-000001 topic=claims.claim-events partition=0 offset=0
KAFKA CONSUMED  event=ClaimReported claim=CLM-SG-2026-000001 partition=0 offset=0
NOTIFY claimant=cust-postman claim=CLM-SG-2026-000001 message="We have received your claim ..."
```

- `KAFKA PUBLISHED` comes from `KafkaClaimEventPublisher` after the broker acknowledged the write (partition/offset prove where it landed). `KAFKA PUBLISH FAILED` would mean the event was lost (see the outbox note in ARCHITECTURE.md).
- `KAFKA CONSUMED` comes from `ClaimNotificationListener` for every event it reads; the partition/offset match the published line.
- `NOTIFY` only appears for claimant-facing events (reported, information requested, settled, rejected).
- Running from the IDE instead of Docker: the same lines appear in the IDE console.

You should see one message per claimant-facing event: claim received, information requested, settled, rejected.

## Redis policy cache

```bash
docker compose logs app | grep "POLICY CACHE"                       # HIT / MISS per lookup
docker compose exec redis redis-cli KEYS 'claims:*'                 # one key per customer
docker compose exec redis redis-cli GET claims:SG:policies:holder:cust-postman
docker compose exec redis redis-cli TTL claims:SG:policies:holder:cust-postman   # seconds left (30 min TTL)
docker compose exec redis redis-cli DEL claims:SG:policies:holder:cust-postman   # force the next read from Postgres
```

Stop Redis (`docker compose stop redis`) and the API keeps working: policies are read from Postgres and the log shows `POLICY CACHE unavailable`. `/actuator/health` then shows `redis: DOWN` (503) for monitoring, while `/actuator/health/readiness` and `/liveness` stay UP (200), so nothing restarts.
