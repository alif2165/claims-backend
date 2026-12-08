# Sequence Diagrams

All flows of the claims backend, as implemented. Diagrams are Mermaid (render on GitHub and in most IDEs).
Every request carries `X-Actor-Id` / `X-Actor-Role`; the deployment serves one region (`CLAIMS_REGION`, SG in these examples).

Participants used below:

| Participant | Code |
|---|---|
| API | `ClaimantController`, `HandlerController`, `WorkloadController` (+ `ActorArgumentResolver`, `ApiExceptionHandler`) |
| Command / Query service | `ClaimCommandService`, `ClaimQueryService`, `WorkloadQueryService` |
| StaffDirectory | role + staff id + same-region check |
| PolicyService / Policy | policy lookup + hard checks; `checkCoverage` (cancelled, period, peril) |
| PolicyCache / Redis | cache-aside for a customer's policies: Redis first, Postgres on a miss, TTL 30 min |
| Claim | the aggregate: state machine, guards, history, reserve, events |
| Publisher | `KafkaClaimEventPublisher` (`@TransactionalEventListener(AFTER_COMMIT)`) |
| Notifications | `ClaimNotificationListener` → `NotificationSender` |

---

## 0. System sequence diagram (overview)

The system as a black box: what each actor sends and gets back across the whole lifecycle.

```mermaid
sequenceDiagram
    autonumber
    actor C as Claimant
    actor H as Handler
    actor M as Manager
    participant S as Claims Backend (region SG)

    C->>S: POST /api/claims (line of business, peril, incident, no policy number)
    S->>S: find the claimant's policy for this line, peril and date
    S-->>C: 201 claim number, policy, SUBMITTED, COVERED or NOT_COVERED (422 if no policy of that line)
    S--)C: notification "We have received your claim"
    H->>S: GET /api/handler/queue
    S-->>H: unassigned claims for my team, oldest first (paged)
    H->>S: GET /api/handler/claims
    S-->>H: my open claims, oldest first (paged)
    H->>S: POST /api/claims/{id}/assign
    S-->>H: 200 IN_REVIEW (409 if someone else took it)
    H->>S: PUT /api/claims/{id}/reserve
    S-->>H: 200 (reserve = estimated liability)
    H->>S: POST /api/claims/{id}/information-requests
    S-->>H: 201 request, AWAITING_INFORMATION
    S--)C: notification "We need more information: ..."
    C->>S: POST .../information-requests/{reqId}/response
    S-->>C: 200 IN_REVIEW
    opt manager moves a stuck claim to another handler
        M->>S: POST /api/claims/{id}/reassign (handlerId, reason)
        S-->>M: 200 (403 other team, 422 handler not in the team, 409 closed claim)
    end
    opt claimant changes their mind while the claim is open
        C->>S: POST /api/claims/{id}/withdraw (reason)
        S-->>C: 200 WITHDRAWN (409 once decided)
        S--)C: notification "has been withdrawn as you requested"
    end
    alt covered and loss above excess
        H->>S: POST /api/claims/{id}/settle (assessed loss)
        S-->>H: 200 SETTLED, payout = min(loss - excess, limit)
        S--)C: notification "settled for 4200 SGD"
    else not covered, or loss within excess (also while awaiting information)
        H->>S: POST /api/claims/{id}/reject (reason code)
        S-->>H: 200 REJECTED (422 if the code doesn't match the coverage check)
        S--)C: notification "not approved. Reason: ..."
    end
    C->>S: GET /api/claims/{id}
    S-->>C: status, timeline, decision (no reserve)
    M->>S: GET /api/teams/{teamId}/workload | performance
    S-->>M: counts by status, per-handler load, cycle times
    M->>S: GET /api/exposure?groupBy=team
    S-->>M: open claims and outstanding reserve per group
```

---

## 1. Report a claim (claimant)

```mermaid
sequenceDiagram
    autonumber
    actor C as Claimant
    participant API as ClaimantController
    participant Cmd as ClaimCommandService
    participant Pol as PolicyService / Policy
    participant R as Redis (PolicyCache)
    participant Teams as TeamRepository
    participant Claim as Claim (aggregate)
    participant DB as PostgreSQL
    participant Pub as KafkaClaimEventPublisher
    participant K as Kafka (claims.claim-events)
    participant N as ClaimNotificationListener

    C->>API: POST /api/claims {lineOfBusiness, peril, incidentDate, description, details, claimant, policyNumber?}
    API->>API: resolve Actor from headers (401 if missing), validate body (400)
    API->>Cmd: report(actor, request)
    Note over Cmd: BEGIN transaction
    Cmd->>Cmd: require role CLAIMANT (403)
    Cmd->>Pol: resolveForClaim(claimant, region, lob, peril, incidentDate, policyNumber?)
    Pol->>R: GET claims:SG:policies:holder:{claimantId}
    alt cache hit
        R-->>Pol: claimant's policies + coverages (JSON)
    else miss, or Redis down
        Pol->>DB: claimant's policies + coverages in this region
        Pol->>R: SET key, TTL 30 min (skipped if Redis is down)
    end
    Pol->>Pol: keep the policies of this line of business
    alt peril doesn't fit the line, no policy of that line, or a given number isn't theirs
        Pol-->>Cmd: 422
    else more than one policy covers the incident and no number given
        Pol-->>Cmd: 422 "send policyNumber to choose"
    else exactly one covers it, or none (closest match is used)
        Pol-->>Cmd: policy (currency, coverages)
    end
    Cmd->>Teams: findByMarketAndLineOfBusiness(CLAIMS_REGION, lob)
    Teams-->>Cmd: team e.g. SG-MOTOR
    Cmd->>Pol: policy.checkCoverage(peril, incidentDate)
    Pol-->>Cmd: COVERED (limit, excess) or NOT_COVERED (issues)
    Cmd->>DB: insert claimant (first report only)
    Cmd->>DB: nextval(claim_number_seq)
    Cmd->>Claim: Claim.report(CLM-SG-2026-000123, policy, peril, coverage check, team, ...)
    Claim->>Claim: status = SUBMITTED, store coverage snapshot, add history row, registerEvent(ClaimReported)
    Cmd->>DB: save claim + history
    Note over Cmd,DB: COMMIT
    Cmd-->>API: claim
    API-->>C: 201 Created {id, claimNumber, status: SUBMITTED, peril, coverageVerdict}
    Note over Pub: AFTER_COMMIT
    Pub->>K: send(key = claimId, ClaimReported JSON incl. region)
    K-->>Pub: ack (partition, offset) → log "KAFKA PUBLISHED"
    K->>N: ClaimReported (group "notifications")
    N->>N: log "KAFKA CONSUMED", dedupe by eventId
    N->>N: NotificationSender: "We have received your claim ..."
```

---

## 2. Handler queue and pick-up (including concurrent pick-up)

```mermaid
sequenceDiagram
    autonumber
    actor H1 as Handler 1
    actor H2 as Handler 2
    participant API as HandlerController
    participant Staff as StaffDirectory
    participant Q as ClaimQueryService
    participant Cmd as ClaimCommandService
    participant Claim as Claim (aggregate)
    participant DB as PostgreSQL
    participant K as Kafka

    H1->>API: GET /api/handler/queue
    API->>Q: queue(actor, page)
    Q->>Staff: require(actor, HANDLER)
    Staff-->>Q: staff member (403 if unknown or other region)
    Q->>DB: claims WHERE team = my team AND status = SUBMITTED ORDER BY reported_at
    DB-->>Q: page of claims
    Q-->>H1: 200 queue (oldest first)

    H1->>API: GET /api/handler/claims?page=0&size=20
    API->>Q: myOpenClaims(actor, page)
    Q->>Staff: require(actor, HANDLER)
    Q->>DB: claims WHERE assigned handler = me AND status IN (IN_REVIEW, AWAITING_INFORMATION) ORDER BY reported_at
    Q-->>H1: 200 page {content, totalElements, totalPages, ...}

    par both handlers click "pick up" at the same time
        H1->>API: POST /api/claims/{id}/assign
        API->>Cmd: assign(actor, id)
        Cmd->>Staff: require(actor, HANDLER)
        Cmd->>DB: load claim (version 0)
        Cmd->>Claim: assignTo(handler1, team)
        Claim->>Claim: same team? unassigned? SUBMITTED → IN_REVIEW, history, registerEvent(ClaimAssigned)
        Cmd->>DB: UPDATE claim ... WHERE version = 0 → version 1
        Note over Cmd,DB: COMMIT
        API-->>H1: 200 IN_REVIEW
    and
        H2->>API: POST /api/claims/{id}/assign
        API->>Cmd: assign(actor, id)
        Cmd->>DB: load claim (version 0, or already IN_REVIEW)
        Cmd->>Claim: assignTo(handler2, team)
        alt claim already assigned when loaded
            Claim-->>Cmd: InvalidTransitionException
        else loaded before handler 1 committed
            Cmd->>DB: UPDATE ... WHERE version = 0 → 0 rows
            DB-->>Cmd: OptimisticLockingFailure
        end
        Note over Cmd,DB: ROLLBACK (no event)
        API-->>H2: 409 Conflict (problem+json)
    end
    Note over K: only Handler 1's ClaimAssigned is published (after commit)
```

---

## 3. Request information and claimant response

```mermaid
sequenceDiagram
    autonumber
    actor H as Handler (assigned)
    actor C as Claimant (owner)
    participant API as API
    participant Cmd as ClaimCommandService
    participant Claim as Claim (aggregate)
    participant DB as PostgreSQL
    participant K as Kafka
    participant N as Notifications

    H->>API: POST /api/claims/{id}/information-requests {question}
    API->>Cmd: requestInformation(actor, id, question)
    Cmd->>Claim: requestInformation(handler, question)
    Claim->>Claim: assigned handler? IN_REVIEW → AWAITING_INFORMATION<br/>new InformationRequest (OPEN), history, registerEvent(InformationRequested)
    Cmd->>DB: save (COMMIT)
    API-->>H: 201 {requestId, question, status: OPEN}
    K-->>N: InformationRequested
    N--)C: "We need more information on claim ...: <question>"

    C->>API: POST /api/claims/{id}/information-requests/{reqId}/response {response}
    API->>Cmd: provideInformation(actor, id, reqId, response)
    Cmd->>Claim: provideInformation(claimant, reqId, response)
    Claim->>Claim: owner? request OPEN? AWAITING_INFORMATION → IN_REVIEW<br/>request ANSWERED, history, registerEvent(InformationProvided)
    Cmd->>DB: save (COMMIT)
    API-->>C: 200 {status: IN_REVIEW}
    Note over K: InformationProvided published (internal, no notification)
```

---

## 4. Set reserve (estimated liability)

```mermaid
sequenceDiagram
    autonumber
    actor H as Handler (assigned)
    participant API as HandlerController
    participant Cmd as ClaimCommandService
    participant Claim as Claim (aggregate)
    participant DB as PostgreSQL
    participant K as Kafka

    H->>API: PUT /api/claims/{id}/reserve {amount: 5000, reason}
    API->>Cmd: setReserve(actor, id, amount, reason)
    Cmd->>Claim: setReserve(handler, 5000, reason)
    Claim->>Claim: assigned handler? not SETTLED/REJECTED? amount ≥ 0?
    Claim->>Claim: ReserveMovement 0 → 5000, current_reserve = 5000, registerEvent(ReserveChanged)
    Cmd->>DB: save (COMMIT)
    API-->>H: 200
    Note over K: ReserveChanged published (internal, no status change, no notification)
```

---

## 5. Decision: settle

```mermaid
sequenceDiagram
    autonumber
    actor H as Handler (assigned)
    actor C as Claimant
    participant API as HandlerController
    participant Cmd as ClaimCommandService
    participant Claim as Claim (aggregate)
    participant DB as PostgreSQL
    participant Pub as Publisher
    participant K as Kafka
    participant N as Notifications

    H->>API: POST /api/claims/{id}/settle {assessedLoss: 6200, note}
    API->>Cmd: settle(actor, id, 6200, note)
    Cmd->>Claim: settle(handler, 6200, note)
    Claim->>Claim: assigned handler? assessed loss > 0?
    alt coverage snapshot is NOT_COVERED
        Claim-->>API: 422 "not covered (PERIL_NOT_COVERED), reject it instead"
    else loss not above excess (e.g. 1500 vs excess 2000)
        Claim-->>API: 422 "does not exceed the excess, reject it with BELOW_EXCESS"
    else covered
        Claim->>Claim: payout = min(6200 - 2000 excess, 80000 limit) = 4200
        Claim->>Claim: IN_REVIEW → SETTLED (409 if AWAITING_INFORMATION)
        Claim->>Claim: assessed_loss, settled_amount, decided_at, history
    end
    Claim->>Claim: release reserve 5000 → 0 (ReserveMovement), registerEvent(ReserveChanged)
    Claim->>Claim: registerEvent(ClaimSettled)
    Cmd->>DB: save (COMMIT)
    API-->>H: 200 {status: SETTLED}
    Pub->>K: ReserveChanged, then ClaimSettled (same key → same partition, in order)
    K-->>N: ClaimSettled
    N--)C: "Your claim ... has been settled for 4200 SGD."
```

---

## 6. Decision: reject

```mermaid
sequenceDiagram
    autonumber
    actor H as Handler (assigned)
    actor C as Claimant
    participant API as HandlerController
    participant Cmd as ClaimCommandService
    participant Claim as Claim (aggregate)
    participant DB as PostgreSQL
    participant K as Kafka
    participant N as Notifications

    H->>API: POST /api/claims/{id}/reject {reasonCode, reason?}
    Note over H,API: allowed while the claim waits for the claimant (settle is not: it still needs the answer)
    alt reasonCode missing
        API-->>H: 400 (validation)
    else reasonCode given
        API->>Cmd: reject(actor, id, reasonCode, reason)
        Cmd->>Claim: reject(handler, reasonCode, reason)
        Claim->>Claim: coverage code (POLICY_CANCELLED, OUTSIDE_POLICY_PERIOD, PERIL_NOT_COVERED) must be in the coverage check, else 422
        Claim->>Claim: OTHER needs a note, else 422, otherwise the code's standard wording is used
        Claim->>Claim: IN_REVIEW or AWAITING_INFORMATION → REJECTED (409 from any other status)
        Claim->>Claim: decision_code, decision_reason, decided_at, history
        Claim->>Claim: open information requests → CANCELLED (the claimant can no longer answer them)
        Claim->>Claim: release reserve if any (ReserveChanged), registerEvent(ClaimRejected)
        Cmd->>DB: save (COMMIT)
        API-->>H: 200 {status: REJECTED}
        K-->>N: ClaimRejected
        N--)C: "Your claim ... was not approved. Reason: ..."
    end
```

---

## 7. Claimant tracks a claim

```mermaid
sequenceDiagram
    autonumber
    actor C as Claimant
    actor S as Staff (handler or manager)
    participant API as ClaimantController
    participant Q as ClaimQueryService
    participant Staff as StaffDirectory
    participant DB as PostgreSQL

    C->>API: GET /api/claims/{id}
    API->>Q: getClaim(actor, id)
    Q->>DB: claim by id AND market = CLAIMS_REGION (+ history, info requests)
    alt not found, or claimant is not the owner
        Q-->>API: NotFound
        API-->>C: 404 (not 403, so ids can't be probed)
    else owner
        Q->>Q: ClaimDetail, claimant view: hide reserve, team, handler
        API-->>C: 200 {status, timeline, informationRequests, decision}
    end
    C->>API: GET /api/claims/mine
    API->>Q: claimsOfClaimant(actor)
    Q->>DB: claims WHERE claimant = me AND market = region ORDER BY reported_at DESC
    API-->>C: 200 list

    S->>API: GET /api/claims/{id}
    API->>Q: getClaim(actor, id)
    Q->>DB: claim by id AND market = CLAIMS_REGION
    Q->>Staff: require(actor, role), same region (403 otherwise)
    alt staff member's team is not the claim's team
        Q-->>API: Forbidden
        API-->>S: 403 (staff only see their own team's claims)
    else same team
        Q->>Q: ClaimDetail, staff view: reserve, team, handler, coverage
        API-->>S: 200 full claim
    end
```

---

## 8. Manager: workload, performance, exposure

```mermaid
sequenceDiagram
    autonumber
    actor M as Manager
    participant API as WorkloadController
    participant W as WorkloadQueryService
    participant Staff as StaffDirectory
    participant DB as PostgreSQL

    M->>API: GET /api/teams/{teamId}/workload
    API->>W: teamWorkload(actor, teamId)
    W->>Staff: require(actor, MANAGER) — same region
    W->>W: manager's team == teamId? (403 otherwise)
    W->>DB: count by status, oldest SUBMITTED, open claims per handler
    API-->>M: 200 {claimsByStatus, unassigned, oldestUnassignedReportedAt, handlers}

    M->>API: GET /api/teams/{teamId}/performance?from&to
    API->>W: teamPerformance(actor, teamId, from, to)
    W->>DB: per handler: settled, rejected, avg hours report→decision, pick-up→decision
    API-->>M: 200 {handlers: [...]}

    M->>API: GET /api/exposure?groupBy=team
    API->>W: exposure(actor, "team")
    W->>W: groupBy in whitelist? (422 otherwise)
    W->>DB: SUM(current_reserve), COUNT(*) WHERE status open AND market = region GROUP BY team, currency
    API-->>M: 200 {lines: [{group, currency, openClaims, totalReserve, unreservedClaims}]}
```

---

## 9. Refused action: nothing saved, no event

```mermaid
sequenceDiagram
    autonumber
    actor H as Handler
    participant API as HandlerController
    participant Cmd as ClaimCommandService
    participant Claim as Claim (aggregate)
    participant DB as PostgreSQL
    participant Pub as Publisher
    participant Err as ApiExceptionHandler

    H->>API: POST /api/claims/{id}/settle (claim is AWAITING_INFORMATION)
    API->>Cmd: settle(...)
    Cmd->>Claim: settle(...)
    Claim-->>Cmd: InvalidTransitionException("cannot move from AWAITING_INFORMATION to SETTLED")
    Note over Cmd,DB: ROLLBACK: no rows written, registered events discarded
    Note over Pub: AFTER_COMMIT never fires → nothing sent to Kafka
    Cmd-->>Err: exception
    Err-->>H: 409 application/problem+json {title: "Invalid claim state", detail}
```

| Exception | HTTP |
|---|---|
| missing / bad actor headers | 401 |
| `ForbiddenException` (wrong role, other team incl. viewing or reassigning its claims, other region, not assigned handler, withdrawing someone else's claim) | 403 |
| `NotFoundException` | 404 |
| `InvalidTransitionException` (e.g. settle while awaiting information, withdraw or reassign a closed claim), optimistic-lock conflict | 409 |
| `BusinessRuleException` (e.g. future incident date, not the claimant's policy, settling an uncovered claim, loss within the excess, bad groupBy) | 422 |
| Bean validation on request body | 400 |

---

## 10. Startup: region check

```mermaid
sequenceDiagram
    autonumber
    participant Ops as Deployment (env CLAIMS_REGION)
    participant App as Spring Boot
    participant Props as ClaimsProperties
    participant FW as Flyway
    participant DB as PostgreSQL
    participant K as Kafka

    Ops->>App: start with CLAIMS_REGION=MY
    App->>Props: bind claims.region, claims.regions (currency, timezone)
    alt CLAIMS_REGION missing or not in catalogue
        Props-->>App: IllegalArgumentException
        App-->>Ops: startup fails: "CLAIMS_REGION is not set ..." / "Unknown region 'XX'"
    else valid
        App->>FW: migrate
        FW->>DB: V1 schema, V2 reference data, V3 policies, V4-V5 statuses (if not applied)
        App->>K: create topic claims.claim-events if missing (3 partitions)
        App->>App: start Kafka listener (group "notifications")
        App->>DB: ALTER DATABASE ... SET timezone TO 'Asia/Kuala_Lumpur' (display only)
        App-->>Ops: log "CLAIMS REGION=MY currency=MYR", /actuator/info shows region MY
    end
```

---

## 11. Manager reassigns a claim

```mermaid
sequenceDiagram
    autonumber
    actor M as Manager
    participant API as HandlerController
    participant Cmd as ClaimCommandService
    participant Staff as StaffDirectory
    participant Claim as Claim (aggregate)
    participant DB as PostgreSQL
    participant K as Kafka

    M->>API: POST /api/claims/{id}/reassign {handlerId, reason?}
    alt handlerId missing
        API-->>M: 400 (validation)
    else
        API->>Cmd: reassign(actor, id, handlerId, reason)
        Cmd->>Staff: require(actor, MANAGER), same region (403 otherwise)
        Cmd->>Staff: requireHandler(handlerId)
        Staff-->>Cmd: handler (422 if unknown, not a handler, or other region)
        Cmd->>DB: load claim
        Cmd->>Claim: reassign(manager, managerTeam, handler, handlerTeam, reason)
        alt manager not in the claim's team
            Claim-->>Cmd: 403
        else new handler not in the claim's team, or already assigned to them
            Claim-->>Cmd: 422
        else claim SETTLED, REJECTED or WITHDRAWN
            Claim-->>Cmd: 409
        else open claim
            Claim->>Claim: SUBMITTED → IN_REVIEW, or same status with a history row "Reassigned from h1 to h2"
            Claim->>Claim: assigned handler = new handler, registerEvent(ClaimReassigned)
            Cmd->>DB: save (COMMIT, version + 1)
            API-->>M: 200 {status, assignedHandlerId}
            Note over K: ClaimReassigned published after commit (no claimant notification)
        end
    end
```

---

## 12. Claimant withdraws a claim

```mermaid
sequenceDiagram
    autonumber
    actor C as Claimant
    participant API as ClaimantController
    participant Cmd as ClaimCommandService
    participant Claim as Claim (aggregate)
    participant DB as PostgreSQL
    participant K as Kafka
    participant N as Notifications

    C->>API: POST /api/claims/{id}/withdraw {reason?}
    API->>Cmd: withdraw(actor, id, reason)
    Cmd->>Cmd: require role CLAIMANT (403)
    Cmd->>DB: load claim
    Cmd->>Claim: withdraw(claimant, reason)
    alt not the claimant's claim
        Claim-->>Cmd: 403
    else already SETTLED, REJECTED or WITHDRAWN
        Claim-->>Cmd: 409
    else SUBMITTED, IN_REVIEW or AWAITING_INFORMATION
        Claim->>Claim: → WITHDRAWN (terminal), decision_reason, decided_at, history
        Claim->>Claim: open information requests → CANCELLED
        Claim->>Claim: release reserve if any (ReserveChanged), registerEvent(ClaimWithdrawn)
        Cmd->>DB: save (COMMIT)
        API-->>C: 200 {status: WITHDRAWN}
        K-->>N: ClaimWithdrawn
        N--)C: "Your claim ... has been withdrawn as you requested."
    end
```
