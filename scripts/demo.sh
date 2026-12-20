#!/usr/bin/env bash
# Walks through onboarding, search, booking, payment (with a replay) and cancellation.
# Needs curl and jq. Start the app in the dev profile first (./mvnw spring-boot:run -Dspring-boot.run.profiles=dev):
# it signs in with the dev profile's fixed code. DAY must be a future Mon-Sat within 90 days.
set -u
BASE=${BASE:-http://localhost:8080/api/v1}
DAY=${DAY:-2027-01-05}   # a future Monday-Saturday
CODE=${CODE:-123456}     # the dev profile's sign-in code

# sign_in ROLE MOBILE -> a session token
sign_in() {
  local challenge
  challenge=$(curl -s -X POST "$BASE/auth/code" -H 'Content-Type: application/json' \
    -d "{\"mobile\": \"$2\", \"role\": \"$1\"}" | jq -r .challengeId)
  curl -s -X POST "$BASE/auth/verify" -H 'Content-Type: application/json' \
    -d "{\"challengeId\": \"$challenge\", \"code\": \"$CODE\"}" | jq -r .token
}
ADMIN="Authorization: Bearer $(sign_in ADMIN 9000000099)"
CUSTOMER="Authorization: Bearer $(sign_in CUSTOMER 9876500001)"
OTHER="Authorization: Bearer $(sign_in CUSTOMER 9876500002)"

echo "== onboard"
MAID_ID=$(curl -s -X POST "$BASE/maids" -H "$ADMIN" -H 'Content-Type: application/json' -d '{
  "name": "Asha", "locality": "Indiranagar", "skills": ["CLEANING", "COOKING"],
  "hourlyRate": 300, "gender": "FEMALE", "rating": 4.7, "timeZone": "Asia/Kolkata",
  "availability": [{"type": "WEEKLY", "days": ["MONDAY","TUESDAY","WEDNESDAY","THURSDAY","FRIDAY","SATURDAY"],
                    "from": "08:00", "to": "20:00"}]
}' | jq -r .id); echo "$MAID_ID"

echo "== search"
curl -s "$BASE/maids/search?locality=Indiranagar&service=CLEANING&start=${DAY}T10:00:00%2B05:30&end=${DAY}T12:00:00%2B05:30&minRating=4.5&gender=FEMALE" | jq -c '.[] | {name: .maid.name, quotedPrice}'

echo "== book"
BOOKING_ID=$(curl -s -X POST "$BASE/bookings" -H "$CUSTOMER" -H 'Content-Type: application/json' -d "{
  \"maidId\": \"$MAID_ID\", \"customerId\": \"cust-1\", \"type\": \"SCHEDULED\", \"service\": \"CLEANING\",
  \"start\": \"${DAY}T10:00:00+05:30\", \"end\": \"${DAY}T12:00:00+05:30\"
}" | tee /dev/stderr | jq -r .id); echo

echo "== double booking -> 409"
curl -s -X POST "$BASE/bookings" -H "$OTHER" -H 'Content-Type: application/json' -d "{
  \"maidId\": \"$MAID_ID\", \"customerId\": \"cust-2\", \"type\": \"SCHEDULED\", \"service\": \"CLEANING\",
  \"start\": \"${DAY}T11:00:00+05:30\", \"end\": \"${DAY}T13:00:00+05:30\"
}"; echo

echo "== pay (twice, same key)"
for i in 1 2; do
curl -s -i -X POST "$BASE/bookings/$BOOKING_ID/payments" -H "$CUSTOMER" -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: pay-001' -d '{"method": "UPI", "details": {"vpa": "customer@okbank"}}' | grep -E '^HTTP|^Idempotent|^\{'
done

echo "== recurring"
curl -s -X POST "$BASE/bookings" -H "$CUSTOMER" -H 'Content-Type: application/json' -d "{
  \"maidId\": \"$MAID_ID\", \"customerId\": \"cust-1\", \"type\": \"RECURRING\", \"service\": \"COOKING\",
  \"start\": \"${DAY}T17:00:00+05:30\", \"end\": \"${DAY}T18:00:00+05:30\",
  \"recurrence\": {\"frequency\": \"WEEKLY\", \"count\": 4}
}" | jq -c '{id, status, n: (.occurrences|length)}'

echo "== cancel"
curl -s -X POST "$BASE/bookings/$BOOKING_ID/cancellations" -H "$CUSTOMER" -H 'Content-Type: application/json' \
  -d '{"scope": "SINGLE_OCCURRENCE"}' | jq -c '{status: .booking.status, refunds, totalRefunded}'

echo "== cancel again -> 409"
curl -s -X POST "$BASE/bookings/$BOOKING_ID/cancellations" -H "$CUSTOMER" -H 'Content-Type: application/json' \
  -d '{"scope": "SINGLE_OCCURRENCE"}'; echo
echo "== 404 / 400"
curl -s -H "$CUSTOMER" "$BASE/bookings/nope"; echo
curl -s -X POST "$BASE/bookings" -H "$CUSTOMER" -H 'Content-Type: application/json' -d "{
  \"maidId\": \"$MAID_ID\", \"customerId\": \"c\", \"type\": \"SCHEDULED\", \"service\": \"CLEANING\",
  \"start\": \"${DAY}T12:00:00+05:30\", \"end\": \"${DAY}T10:00:00+05:30\"}"; echo
