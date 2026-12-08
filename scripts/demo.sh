#!/usr/bin/env bash
# Walkthrough demo: claimant report -> handler assessment -> decision -> manager view.
# Needs: curl, jq, and the stack running (docker compose up --build).
set -euo pipefail
BASE=${BASE:-http://localhost:8080}
CLAIMANT=(-H "X-Actor-Id: cust-postman" -H "X-Actor-Role: CLAIMANT")
HANDLER=(-H "X-Actor-Id: sg-motor-handler-1" -H "X-Actor-Role: HANDLER")
HANDLER2=(-H "X-Actor-Id: sg-motor-handler-2" -H "X-Actor-Role: HANDLER")
MANAGER=(-H "X-Actor-Id: sg-motor-manager" -H "X-Actor-Role: MANAGER")
JSON=(-H "Content-Type: application/json")
step() { printf '\n\033[1m== %s\033[0m\n' "$1"; }

step "1. Claimant checks their policies, then reports a motor claim (this deployment serves region SG)"
curl -s "$BASE/actuator/info" | jq .
curl -s "${CLAIMANT[@]}" "$BASE/api/policies/mine" | jq '.[] | {policyNumber, status, perils: [.coverages[].peril]}'
CLAIM=$(curl -s "${CLAIMANT[@]}" "${JSON[@]}" -X POST "$BASE/api/claims" -d '{
  "policyNumber": "SG-MOTOR-0002", "peril": "ACCIDENTAL_DAMAGE",
  "incidentDate": "2026-12-01", "incidentDescription": "Rear-ended at a junction on Orchard Road",
  "incidentDetails": {"vehicleReg": "SGX1234A", "thirdPartyInvolved": true},
  "claimant": {"name": "Tan Wei", "email": "tan.wei@example.com"}}')
echo "$CLAIM" | jq .
ID=$(echo "$CLAIM" | jq -r .id)

step "2. Handler sees it in the SG-MOTOR queue and picks it up"
curl -s "${HANDLER[@]}" "$BASE/api/handler/queue" | jq '.content[] | {claimNumber, status, reportedAt}'
curl -s "${HANDLER[@]}" -X POST "$BASE/api/claims/$ID/assign" | jq '{claimNumber, status, assignedHandlerId}'

step "3. A second handler tries to pick up the same claim -> 409"
curl -s "${HANDLER2[@]}" -X POST "$BASE/api/claims/$ID/assign" | jq .

step "4. Handler sets a reserve (estimated liability) and asks for more information"
curl -s "${HANDLER[@]}" "${JSON[@]}" -X PUT "$BASE/api/claims/$ID/reserve" \
  -d '{"amount": 5000, "reason": "Workshop estimate"}' | jq '{claimNumber, status}'
REQ=$(curl -s "${HANDLER[@]}" "${JSON[@]}" -X POST "$BASE/api/claims/$ID/information-requests" \
  -d '{"question": "Please provide the police report number"}')
echo "$REQ" | jq .
REQ_ID=$(echo "$REQ" | jq -r .id)

step "5. Settling while we wait for the claimant is not allowed -> 409"
curl -s "${HANDLER[@]}" "${JSON[@]}" -X POST "$BASE/api/claims/$ID/settle" -d '{"assessedLoss": 6200}' | jq .

step "6. Manager: team workload and outstanding exposure"
curl -s "${MANAGER[@]}" "$BASE/api/teams/SG-MOTOR/workload" | jq .
curl -s "${MANAGER[@]}" "$BASE/api/exposure?groupBy=lineOfBusiness" | jq .

step "7. Claimant answers the request"
curl -s "${CLAIMANT[@]}" "${JSON[@]}" -X POST "$BASE/api/claims/$ID/information-requests/$REQ_ID/response" \
  -d '{"response": "Police report PR-2026-889"}' | jq '{claimNumber, status}'

step "8. Handler settles: assessed loss 6,200 minus the 2,000 excess = payout 4,200"
curl -s "${HANDLER[@]}" "${JSON[@]}" -X POST "$BASE/api/claims/$ID/settle" \
  -d '{"assessedLoss": 6200, "note": "Repair invoice verified"}' | jq '{claimNumber, status}'

step "9. Claimant tracks the claim: decision + timeline (no internal reserve)"
curl -s "${CLAIMANT[@]}" "$BASE/api/claims/$ID" | jq .

step "10. Manager: performance and exposure after settlement"
curl -s "${MANAGER[@]}" "$BASE/api/teams/SG-MOTOR/performance" | jq .
curl -s "${MANAGER[@]}" "$BASE/api/exposure?groupBy=lineOfBusiness" | jq .

step "Claimant notifications sent from Kafka events (app logs)"
echo "docker compose logs app | grep NOTIFY"
