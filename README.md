# Maid booking service (the server)

The backend behind Maid on Demand: one Spring Boot service that the customer app, the partner app and the admin
portal all talk to. It owns every rule: who is free when, what a visit costs, holding a slot, paying exactly once,
refunds by notice given, handing a job to the next professional, the visit's start code, photos and location
checks, and what each admin role may do. It also serves the customer app's words, Home and shop, so most changes
need no app release.

| | |
|---|---|
| Runs on | Java 17+ (any OS); PostgreSQL optional (tested with 17) |
| Serves | the customer and partner apps (`/api/v1/**`), the admin portal (`/admin/`), Swagger UI, two plain web pages |
| Code | `src/main/java/com/example/maidbooking/` in four layers: `api`, `application`, `domain`, `infrastructure` |

## Run it in 5 minutes

You need Java 17. Maven comes with the wrapper; PostgreSQL is optional.

```bash
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev     # http://localhost:8080, data in memory
```

- **Swagger UI:** <http://localhost:8080/swagger-ui.html>. Every endpoint (124) with its request and response, and a
  form to call it. To call signed-in endpoints: `POST /api/v1/auth/code` with `{"role": "CUSTOMER", "mobile":
  "9876543210"}`, then `POST /api/v1/auth/verify` with the returned `challengeId` and the code `123456`, and paste the
  token into **Authorize**. The OpenAPI document is at `/v3/api-docs` (`/v3/api-docs.yaml` for YAML).
- **Sign-in numbers:** any number for a customer; `9000000001` to `9000000009` (Bengaluru) and `9000000201` to
  `9000000221` (seven other cities) for professionals; `9000000099` for the admin. The code is always 123456 in `dev`.
- **Keep data across restarts:** `createdb -O maid maidbooking`, then add the `postgres` profile (`dev,postgres`).

Outside `dev` the server refuses to start without `AUTH_TOKEN_SECRET`; see *Build and run* below.

## App flow

What happens on the server during the booking recorded in the apps' walkthrough
([customer](https://github.com/Ar-j-u-n/maid-on-demand/blob/main/shared/README.md#app-flow), [partner](https://github.com/Ar-j-u-n/maid-on-demand/blob/main/partner/README.md#app-flow)):

```mermaid
sequenceDiagram
  participant C as Customer app
  participant S as maid-booking
  participant P as Partner app
  C->>S: POST /auth/code, /auth/verify (code 123456 in dev)
  C->>S: GET /app/home, /catalogue (words, sections, photos)
  C->>S: POST /cart/quote (priced on every change)
  C->>S: POST /cart/bookings + Idempotency-Key
  Note over S: 10-minute hold, best-rated free professional chosen
  C->>S: POST /bookings/{id}/payments + Idempotency-Key
  S-->>P: GET /events: new request (ids only; push when closed)
  P->>S: POST /bookings/{id}/acceptance
  S-->>C: GET /events: booking confirmed
  P->>S: on-the-way, location points, arrived (with GPS fix)
  P->>S: POST before photo (stamped: time, place, phone, booking)
  P->>S: POST .../occurrences/{id}/start with the customer's 4-digit code
  P->>S: POST after photo, then .../complete
  S-->>C: visit complete, photos (signed links)
```

1. **Sign-in** opens a session (its hash is stored, never the token) and records which app and phone it is.
2. **Pricing** is the server's alone: the app shows the quote line by line, GST inside, in paise.
3. **Booking** holds the slot for 10 minutes under a per-professional lock (a Postgres advisory lock across servers),
   so two customers can't get the same slot.
4. **Paying** twice with the same key returns the first payment and charges nothing; a different body with the same
   key is refused.
5. **Dispatch:** if the professional declines or doesn't answer, the next free one nearby is asked; if nobody is
   left, the customer is refunded in full.
6. **The visit** moves through accepted, on the way, arrived, started, done. Starting needs the before photos and the
   right code; finishing needs the after photos. Each step is checked against the state on the server.

## Video

The server has no screen of its own; the two app videos show it at work, one booking from both sides
([Maid on Demand README](https://github.com/Ar-j-u-n/maid-on-demand#video)).

## Architecture

```mermaid
flowchart TB
  subgraph Clients
    CA["Customer app"]
    PA["Partner app"]
    AP["Admin portal"]
  end
  subgraph Server["maid-booking (Spring Boot 3.5)"]
    F["Filters and interceptors<br/>StrictPathFilter, ClientInfoFilter,<br/>RateLimit, Auth (@Access), Integrity"]
    API["api: controllers, DTOs,<br/>RFC 7807 errors"]
    APP["application: services<br/>(booking, cart, payment, dispatch,<br/>support, photos ...)"]
    DOM["domain: models and rules,<br/>no Spring"]
    INF["infrastructure: storage, locks,<br/>payment gateway (mock), push, photos"]
  end
  Clients -->|"HTTPS + Bearer token"| F --> API --> APP --> DOM
  APP --> INF
  INF --> DB[("In memory, or PostgreSQL<br/>(Flyway V1 to V16)")]
  INF -.->|"LISTEN/NOTIFY<br/>advisory locks"| DB
```

- **Four layers, one direction.** `api` turns HTTP into calls, `application` runs the use cases, `domain` holds the
  rules as plain Java (no Spring), `infrastructure` plugs in storage, locks, the payment gateway, push and photos.
  Each storage port has an in-memory and a PostgreSQL implementation, tested against the same expectations.
- **Access by handler.** Every endpoint declares `@Access` (public, customer, partner, admin) and admin endpoints an
  `@Area`; a handler without one is refused, and `AccessRulesTest` fails the build if one is missing.
- **Several servers.** With PostgreSQL, locks are advisory locks and live updates travel by `LISTEN/NOTIFY`, so the
  service can run as more than one instance (`TwoServersTest`).

## Tech stack

| Layer | Choice | Why |
|---|---|---|
| Language | Java 17 | Long-term support; records for requests, responses and domain values |
| Framework | Spring Boot 3.5 (web MVC, validation, JDBC) | Well known; no ORM, so every query is visible |
| Database | PostgreSQL via JDBC (tested with 17), Flyway migrations; or in memory | The demo runs with no database; production keeps everything |
| API docs | springdoc-openapi 2.8 (Swagger UI) | Generated from the code, so it can't drift; on in `dev` only |
| Errors | RFC 7807 problem details with stable `code`s | Clients decide by status and code, never by message text |
| Tests | JUnit 5, Spring MockMvc, a real PostgreSQL when present | |
| Build | Maven (wrapper included) | |

## Decisions and trade-offs

- **Hold, then pay, with an idempotency key for each.** A slot is secured before money moves, and every failure is
  either "nothing charged" or "charged, slot safe". Costs a second round trip.
- **No ORM.** Plain JDBC with explicit SQL: more code, but every query and lock is visible and reviewable.
- **In memory by default.** Anyone can run it with nothing installed; the PostgreSQL profile is one flag away and
  runs the same tests.
- **Payments, SMS and pushes are simulated** behind ports (`PaymentGateway`, `OtpSender`, `PushSender`) with the real
  senders' shape, so a provider is a new class, not a redesign. Real FCM and APNs senders are written and start
  when their credentials are set.
- **The server stamps visit photos** and checks the arrival location (simulated or far from the address), so the
  evidence doesn't depend on the phone. Both checks are off in `dev` so an emulator can run the walkthrough.

## Tests

541 tests: domain rules, concurrency (racing checkouts and holds), both storage implementations, every endpoint over
HTTP, access rules, safe settings, two servers on one database, rate limits.

```bash
./mvnw test        # runs the PostgreSQL tests too when a local maidbooking_test database is reachable
```

The app side has a contract suite that runs the same scenarios against this server
(`../maid-on-demand/scripts/contract-test.sh`).

**CI** ([.github/workflows/ci.yml](.github/workflows/ci.yml), GitHub Actions) runs `./mvnw verify` on every pull
request and every push to main, against a PostgreSQL 17 service it starts, so the PostgreSQL tests always run
there: a skipped test fails the run. The run's summary page lists the counts. Dependabot opens pull requests for
Maven and GitHub Actions updates ([.github/dependabot.yml](.github/dependabot.yml)). The same check on a laptop:

```bash
createdb -O maid maidbooking_test   # once
./mvnw verify && python3 scripts/ci-test-summary.py --no-skips 'target/surefire-reports/TEST-*.xml'
```

## Known limits

- Payments, SMS codes and pushes are simulated; nothing reaches a bank, a phone network or Apple and Google.
- Device integrity (Play Integrity, App Attest) is wired but off until the apps are published.
- OpenStreetMap place lookups are for testing only.
- Some sentences are still built in Java rather than taken from the word list, so they can't be translated yet.
- The two plain web pages (`/` and `/ops.html`) have no automated tests.

## How it was built

Started from the brief's core (onboarding, search, booking, payments, cancellation) with tests for each rule, then
grew with the apps: sign-in and access rules, PostgreSQL storage, the server-driven customer app, the partner app's
endpoints, the cart, Money, support and refunds, tracking, admin roles, rate limits and running as several servers,
device details and visit photos. Every change ran the whole suite. How AI tools were used is in
[AI_USAGE.md](https://github.com/Ar-j-u-n/maid-on-demand/blob/main/AI_USAGE.md).

## Reference

Everything below is the detailed reference: running and storage, every endpoint and error code, and each feature's
rules and settings.

## Build and run

```bash
./mvnw test                 # unit, concurrency, storage, HTTP and access-rule tests
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev   # http://localhost:8080, in memory
# or
./mvnw package && java -jar target/maid-booking-0.1.0.jar --spring.profiles.active=dev

# PostgreSQL:
createuser maid --pwprompt   # password "maid", or set DB_USER / DB_PASSWORD
createdb -O maid maidbooking
java -jar target/maid-booking-0.1.0.jar --spring.profiles.active=dev,postgres
# or
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev,postgres
```

**Which profile keeps what.** `dev` on its own keeps everything in memory: restarting the server forgets addresses,
bookings, Money and every sign-in, so the apps have to sign in again. `dev,postgres` keeps the dev conveniences (code
123456, demo data) but stores everything, sessions included, in PostgreSQL, so a restart loses nothing and the apps
stay signed in. The demo data is only added where it is missing, so restarting `dev,postgres` doesn't duplicate it.
The default stays `dev` alone, which needs no database.

**Secure by default.** Sign-in is always required and there is no built-in token secret: without the `dev`
profile the server refuses to start unless `AUTH_TOKEN_SECRET` is set (32 characters or more). The `dev` profile
(`application-dev.yml`) is for a laptop only: it adds a development token secret, the fixed sign-in code 123456
and the admin number 9000000099. Outside `dev` the server also refuses to start with a fixed code or with
`auth.enforce: false`.

The `postgres` profile reads `DB_URL` (default `jdbc:postgresql://localhost:5432/maidbooking`), `DB_USER` and
`DB_PASSWORD`, and Flyway creates the tables on start (`src/main/resources/db/migration`). The storage
tests run against a local `maidbooking_test` database when one is reachable, and are skipped otherwise.

Once it's running:

- **Customer app** at <http://localhost:8080/>. A mobile-first booking app: pick an area and a service, choose
  *Now*, *Later* (date and time chips) or *Repeat* (weekly or daily, number of visits), pick from the maids who are
  free, pay by UPI, card or wallet, and manage visits under *Bookings*, where cancelling shows the refund first.
  Started empty (`demo-data.seed: false`), it points to the ops console, where an admin onboards professionals.
  Booking needs a customer sign-in (Account). On a wide screen the app sits in a
  phone-width column.
- **Ops console** at <http://localhost:8080/ops.html>. Onboard maids, see each maid's week as a timeline (working
  hours, held and paid visits), book for any customer, try idempotent payment replays, and watch every API call
  with its status code and JSON in the *Requests* panel.
- **Admin portal** at <http://localhost:8080/admin/> when started with `--admin.portal-dir=<folder>`, the built
  portal from `../maid-on-demand` (`./gradlew runAdmin` there builds it and starts this server). Sign in as the
  demo admin `9000000099` with the code 123456: review applicants, edit or suspend professionals and customers,
  adjust Money, move or cancel bookings, read the activity log. Without the setting, `/admin/` isn't served.
- **Swagger UI** at <http://localhost:8080/swagger-ui.html> lists every endpoint and lets you call it from a form.
  The OpenAPI document is at `/v3/api-docs`.

- **Maid on Demand** (the Kotlin Multiplatform app in `../maid-on-demand`) can use this server: in its developer
  menu choose *Backend → Server*. See *Serving the Maid on Demand app* below.
- **The partner app** (for the professionals themselves) signs in by mobile number and works the jobs customers
  book. See *Serving the partner app* below.

The server starts with 30 demo professionals (all fictional): nine in Bengaluru (Indiranagar, Koramangala and HSR
Layout, logins `9000000001` to `9000000009`) and three in each of Mumbai, Delhi, Hyderabad, Chennai, Pune, Kolkata
and Ahmedabad (`9000000201` to `9000000221`, ids like `pro-sanjana-mumbai`), plus two applicants waiting for an
admin's review (Nisha Thomas `9000000010`, Deepa Kulkarni `9000000011`) (`demo-data.seed: true` in
`application.yml`; set it to `false` to start empty). Every served city has professionals for cleaning, dishes,
cooking and laundry, at least one who does all four (so a mixed cart can be booked), and Bengaluru, Mumbai and Delhi
have babysitting and elder care help. Seeding only adds professionals whose id isn't there yet, so an existing
database gains the new cities on its next start without touching anyone already stored, except that a stored demo
professional missing a skill the demo data now gives them gains it at the demo rate. Both front ends are static files in `src/main/resources/static` (`index.html`, `app.css`, `app.js` for the customer
app; `ops.html`, `ops.css`, `ops.js` for the console): plain HTML, CSS and JavaScript with no build step, using only
the public API below. In memory, restarting the app clears the data.

Every front end signs in with a code. The web customer app asks on its Account page; the ops console asks for an
admin when it opens and for a customer when you first book, pay or cancel (those are a customer's actions, not an
admin's). Both keep the token for the browser tab only (`signin.js`). `scripts/demo.sh` signs in each role itself.

## Try it

`scripts/demo.sh` runs the whole flow below. It needs `curl` and `jq`. Set `DAY` to a future Monday–Saturday within
90 days, e.g. `DAY=2027-01-05 scripts/demo.sh`.

```bash
BASE=http://localhost:8080/api/v1
DAY=2027-01-05

# Sign in (dev profile: the code is always 123456). Every call below sends one of these headers.
sign_in() {
  local challenge=$(curl -s -X POST $BASE/auth/code -H 'Content-Type: application/json' \
    -d "{\"mobile\": \"$2\", \"role\": \"$1\"}" | jq -r .challengeId)
  curl -s -X POST $BASE/auth/verify -H 'Content-Type: application/json' \
    -d "{\"challengeId\": \"$challenge\", \"code\": \"123456\"}" | jq -r .token
}
ADMIN="Authorization: Bearer $(sign_in ADMIN 9000000099)"
CUSTOMER="Authorization: Bearer $(sign_in CUSTOMER 9876500001)"

# Onboard a maid (weekly working hours, read in their time zone)
MAID_ID=$(curl -s -X POST $BASE/maids -H "$ADMIN" -H 'Content-Type: application/json' -d '{
  "name": "Asha", "locality": "Indiranagar", "skills": ["CLEANING", "COOKING"],
  "hourlyRate": 300, "gender": "FEMALE", "rating": 4.7, "timeZone": "Asia/Kolkata",
  "availability": [{"type": "WEEKLY", "days": ["MONDAY","TUESDAY","WEDNESDAY","THURSDAY","FRIDAY","SATURDAY"],
                    "from": "08:00", "to": "20:00"}]}' | jq -r .id)

# Search: locality, service and window are required; minRating, maxPrice, skills, gender are optional
curl -s "$BASE/maids/search?locality=Indiranagar&service=CLEANING&start=${DAY}T10:00:00%2B05:30&end=${DAY}T12:00:00%2B05:30&minRating=4.5&gender=FEMALE"

# Are they free for a window?
curl -s "$BASE/maids/$MAID_ID/availability?start=${DAY}T04:30:00Z&end=${DAY}T06:30:00Z"

# Scheduled booking → 201, PENDING_PAYMENT
BOOKING_ID=$(curl -s -X POST $BASE/bookings -H "$CUSTOMER" -H 'Content-Type: application/json' -d "{
  \"maidId\": \"$MAID_ID\", \"type\": \"SCHEDULED\", \"service\": \"CLEANING\",
  \"start\": \"${DAY}T10:00:00+05:30\", \"end\": \"${DAY}T12:00:00+05:30\"}" | jq -r .id)

# Instant booking: starts now (409 if it's outside their working hours right now)
curl -s -X POST $BASE/bookings -H "$CUSTOMER" -H 'Content-Type: application/json' -d "{
  \"maidId\": \"$MAID_ID\", \"type\": \"INSTANT\", \"service\": \"COOKING\", \"durationMinutes\": 60}"

# Recurring booking: weekly × 4, one occurrence per visit
curl -s -X POST $BASE/bookings -H "$CUSTOMER" -H 'Content-Type: application/json' -d "{
  \"maidId\": \"$MAID_ID\", \"type\": \"RECURRING\", \"service\": \"COOKING\",
  \"start\": \"${DAY}T17:00:00+05:30\", \"end\": \"${DAY}T18:00:00+05:30\",
  \"recurrence\": {\"frequency\": \"WEEKLY\", \"count\": 4}}"

# Pay. Send it twice: the second answer is 200 + "Idempotent-Replayed: true", same payment, no second charge
curl -s -i -X POST $BASE/bookings/$BOOKING_ID/payments -H "$CUSTOMER" -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: pay-001' -d '{"method": "UPI", "details": {"vpa": "customer@okbank"}}'
# Recurring bookings: add "occurrenceId" to pay one visit; leave it out to pay every unpaid visit, one charge each
# (keys pay-001#1, #2, ...; stops at the first decline; 409 NOTHING_TO_PAY when none is left).
# CARD → {"cardToken": "tok_visa_4242"}; WALLET → {"walletId": "paytm-123"};
# BALANCE → no details: paid from the customer's in-app balance (see *The balance*)

# Cancel → slot freed at once, refund by notice given
curl -s -X POST $BASE/bookings/$BOOKING_ID/cancellations -H "$CUSTOMER" -H 'Content-Type: application/json' \
  -d '{"scope": "SINGLE_OCCURRENCE"}'
# Recurring: {"scope": "SINGLE_OCCURRENCE", "occurrenceId": "..."} or {"scope": "ENTIRE_SERIES"}; {} cancels them all
# Add "refundTo": "BALANCE" to have a card or UPI refund land in the balance at once

curl -s $BASE/bookings/$BOOKING_ID -H "$CUSTOMER"   # "cancel": {"allowed", "reason"}: the server's own cancel rule
curl -s $BASE/payments/<paymentId> -H "$CUSTOMER"
```

The mock gateway declines any instrument that contains `decline`, e.g. `tok_decline` or `decline@okbank`.

### Endpoints

| Method | Path | |
|---|---|---|
| POST | `/api/v1/maids` | onboard |
| GET | `/api/v1/maids` | all maids, by name |
| GET | `/api/v1/maids/{id}` | |
| GET | `/api/v1/maids/search?city&locality&service&start&end[&minRating&maxPrice&skills&gender]` | discovery: with `city`, everyone in the city, `locality` (optional) first; without it, `locality` is required and matched exactly |
| GET | `/api/v1/maids/{id}/availability?start&end` | free for this window? |
| GET | `/api/v1/maids/search/day?city&locality&service&date[&timeOfDay&minRating&maxPrice]` | who has an open 60-min visit that day; `city` and `locality` as in `/search` |
| GET | `/api/v1/cities` | public: the 30 cities `[{"id","name","state","served","professionals"}]`, served ones first |
| GET | `/api/v1/cities/match?name&pincode&lat&lng` | public: the city for a place (name or alias, else pincode, else nearest centre within 40 km); 404 `CITY_UNKNOWN` |
| GET | `/api/v1/app/bootstrap?app=customer` | public: `{version, copy, config}`: the app's words and settings (see *The server-driven customer app*) |
| GET | `/api/v1/app/version?app=customer\|partner&platform=android\|ios&version&build` | public: is this build current? `{latestVersion, latestBuild, minimumBuild, update: NONE\|SOFT\|HARD, storeUrl, title, message, releaseNotes}` (see *App updates*) |
| GET | `/api/v1/catalogue?city` | public: categories and every service with prices for the city, ready to show |
| GET | `/api/v1/app/home?city&addressId` | optional sign-in: the home screen (header, wallet and gift badges, hero, Instant, sections, notice, sign-off wordmark) |
| POST | `/api/v1/places/resolve` | public: `{lat,lng,street,area,city,pincode}` under the map pin → our city, `served`, `title`, `subtitle`, `notice` |
| POST | `/api/v1/cart/quote` | optional sign-in: `{city,items:[{serviceId,minutes}],mode,start,tip[,coupon,usePass,repeat]}` → the bill, line by line, `promo`, `repeat` and any `problem` |
| POST | `/api/v1/cart/slots` | optional sign-in: `{city,area,items}` → Instant, and times by day and part of day when someone can do every item |
| POST | `/api/v1/cart/bookings` | customers: `{addressId,city,items,mode,start,tip,boost[,coupon,usePass,repeat]}`, optional `Idempotency-Key`: the server picks the professional → 201; 409 `NO_PROFESSIONAL`, or `BOOST_NEEDED` when only a boost would find someone and `boost` isn't true |
| GET | `/media/{file}.jpg` | public photos the apps show, cached for a day |
| POST | `/api/v1/waitlist` | public: `{"city","pincode","mobile"}` (city as typed; the others optional): hear when we arrive → 201 |
| GET | `/api/v1/maids/{id}/slots?service&date[&durationMinutes]` | their open visits that day, each with any surcharge, and the price |
| POST | `/api/v1/bookings` | INSTANT / SCHEDULED / RECURRING; optional `Idempotency-Key`, `customer` and `tip` |
| GET | `/api/v1/bookings?customerId&maidId` | newest first; both filters optional |
| GET | `/api/v1/bookings/{id}` | |
| GET | `/api/v1/bookings/{id}/payments` | every attempt, including declined and refunded |
| POST | `/api/v1/bookings/{id}/payments` | header `Idempotency-Key` required |
| POST | `/api/v1/bookings/{id}/cancellations` | SINGLE_OCCURRENCE / ENTIRE_SERIES (left out: the one visit, or every visit of a weekly booking); optional `Idempotency-Key` |
| GET | `/api/v1/bookings/{id}/cancellations/preview[?scope&occurrenceId]` | what that cancellation would refund; changes nothing |
| POST | `/api/v1/quotes` | `{"maidId","service","start"[,"durationMinutes","tip"]}`: the bill for one visit (see *Prices and rules*) |
| GET | `/api/v1/rules/current` | the rule set in force; public |
| GET | `/api/v1/coupons` | optional sign-in: the coupons on offer now, with their conditions in words |
| GET | `/api/v1/pass` | customers: the Pass on sale (price, visits, days, longest visit) and theirs, with `visitsLeft` |
| POST | `/api/v1/pass` | customers: `{method, details}` with an Idempotency-Key → 201 (200 + `Idempotent-Replayed` when repeated); 409 `PASS_ALREADY_ACTIVE`, `PASS_UNAVAILABLE`, `PAYMENT_DECLINED` |
| GET | `/api/v1/admin/coupons` | admins: every coupon with `conditions` and `used` (visits holding or paid with it) |
| PUT | `/api/v1/admin/coupons/{code}` | admins: set up or change one `{title,description,kind,amount,maxDiscount,minOrder,validFrom,validUntil,firstBookingOnly,perCustomer,active}` |
| GET | `/api/v1/admin/catalogue` | admins: the newest catalogue version with categories, skills and city price factors; `/versions` lists them all |
| PUT | `/api/v1/admin/catalogue/services/{id}` | admins: add or change one service `{baseVersion,note,...}`; published as the next version at once; 409 `CATALOGUE_CHANGED` when `baseVersion` isn't the newest |
| PUT | `/api/v1/admin/catalogue/prices` | admins: `{baseVersion,note,defaultPriceFactor,priceFactors}`, the city price factors |
| GET | `/api/v1/admin/rules` | admins: every version, newest first; `/admin/rules/{version}` for one |
| POST | `/api/v1/admin/rules` | admins: publish a new version `{"baseVersion","effectiveFrom","note","pricing","slots","cancellation","partner"[,"wallet","pass"]}` → 201; 409 `RULES_CHANGED` when `baseVersion` isn't the newest |
| GET | `/api/v1/payments/{id}` | |
| GET | `/api/v1/wallet` | the signed-in customer's balance: cash, bonus, next expiry, latest 50 entries, top-up rules |
| POST | `/api/v1/wallet/top-ups` | `{"amount","method","details"}` with UPI or CARD; header `Idempotency-Key` required → 201 |
| GET | `/api/v1/wallet/referral` | the customer's code (once unlocked), rewards and friends joined |
| POST | `/api/v1/wallet/referral` | `{"code"}`: a new customer uses a friend's code; answers with the balance |
| GET | `/api/v1/admin/wallets/{accountId}` | admins: any customer's balance |
| POST | `/api/v1/admin/wallets/{accountId}/adjustments` | admins: `{"bucket","amount","note"}`, positive or negative → 201; audited |
| POST | `/api/v1/auth/code` | `{"role","mobile"}` → 201 `{challengeId, expiresAt, resendAt}`: sends a sign-in code |
| POST | `/api/v1/auth/verify` | `{"challengeId","code"}` → `{token, expiresAt, newAccount, account}` |
| POST | `/api/v1/auth/sign-out` | ends this session; 204 |
| GET / PATCH | `/api/v1/me` | the signed-in account; PATCH `{"name","email"}` |
| GET | `/api/v1/me/deletion` | what deleting the account would remove and keep, and what blocks it |
| DELETE | `/api/v1/me` | `{"confirm":"DELETE"}`: deletes the account (see *Accounts and sign-in*) |
| GET / POST | `/api/v1/me/addresses` | customers: their saved addresses, oldest first; POST adds one → 201 (at most 10, then 409 `ADDRESS_LIMIT`) |
| PUT / DELETE | `/api/v1/me/addresses/{id}` | customers: replace one, or remove it → 204; someone else's is a 404 |
| GET | `/api/v1/admin/audit?limit&targetId&actorId` | admins: who did what, newest first |
| GET | `/api/v1/admin/dashboard` | admins: applications waiting, today's visits by state, money collected and refunded, Money held, and the `waitlist` (cities asked for, most asked first) |
| GET | `/api/v1/admin/partners?status&q&city` | admins: professionals by status (APPLIED, APPROVED, REJECTED, SUSPENDED, DELETED), search and city |
| GET / PATCH | `/api/v1/admin/partners/{maidId}` | admins: one professional with profile and jobs; PATCH `{"name","city","locality","bio","languages","experienceYears"}` |
| POST | `/api/v1/admin/partners/{maidId}/status` | admins: `{"status","reason"}`; reject and suspend need a reason; suspend signs them out |
| PUT | `/api/v1/admin/partners/{maidId}/schedule` | admins: the same body as the professional's own schedule call |
| GET / DELETE | `/api/v1/admin/partners/{maidId}/deletion`, `/api/v1/admin/partners/{maidId}` | admins: what deleting would do; DELETE `{"reason"}` |
| GET | `/api/v1/admin/customers?q` | admins: customers by name, number or email |
| GET / PATCH | `/api/v1/admin/customers/{accountId}` | admins: one customer with Money and bookings; PATCH `{"name","email"}` |
| POST | `/api/v1/admin/accounts/{accountId}/status` | admins: `{"state","reason"}` ACTIVE or SUSPENDED (needs a reason; signs them out); not your own account |
| GET / DELETE | `/api/v1/admin/accounts/{accountId}/deletion`, `/api/v1/admin/accounts/{accountId}` | admins: what deleting would do; DELETE `{"reason"}` |
| GET | `/api/v1/admin/accounts/{accountId}/devices` | admins: the account's signed-in devices, most recently used first: `[{id, client: {app, version, build, platform, os, device, locale, timeZone, installId}, signedInAt, lastSeenAt}]` (see *Devices and device integrity*) |
| POST | `/api/v1/admin/accounts/{accountId}/devices/{id}/sign-out` | admins who may change customers: signs that device out at once (its next call is 401 `SESSION_ENDED`); audited `SESSION_REVOKED`; the devices left; 404 when it isn't signed in |
| GET | `/api/v1/admin/bookings?q&day&status` | admins: bookings by id, customer or professional, day and status |
| GET | `/api/v1/admin/bookings/{id}` | admins: the booking, the customer's name and number, and its history |
| POST | `/api/v1/admin/bookings/{id}/notes` | admins: `{"note"}` for the team; audited |
| POST | `/api/v1/admin/bookings/{id}/cancellations` | admins: `{"reason","refundTo"}` ORIGINAL or BALANCE, under the booking's refund rules |
| POST | `/api/v1/admin/bookings/{id}/reassignment` | admins: `{"maidId","reason"}` to a listed professional who offers the service and is free; they accept it afresh |
| POST | `/api/v1/partners/session` | old partner sign-in by number alone; refused (`USE_CODE_SIGN_IN`) when sign-in is enforced |
| GET | `/api/v1/partners/me` | where the signed-in professional stands: `stage` (NOT_APPLIED, APPLIED, APPROVED, REJECTED, SUSPENDED), the reviewer's `note`, `appliedAt`, `mobile` and the `professional` once they have applied |
| POST | `/api/v1/partners/applications` | `{"name","gender","city","locality","experienceYears","languages","bio","days","from","to","services"}`: apply, or send a rejected application again (no `city`: Bengaluru); 409 `ALREADY_APPROVED` |
| GET | `/api/v1/partners/{maidId}/jobs` | their paid (and paid-then-cancelled) visits, earliest first |
| GET | `/api/v1/partners/{maidId}/earnings?from&to` | completed visits and kept fees after commission; dates optional |
| GET | `/api/v1/partners/{maidId}/payouts` | the statement: `earned`, `paidOut`, `available`, `minimum` and every visit, fee and payout, newest first |
| POST | `/api/v1/partners/{maidId}/payouts` | `{"amount"}` with an Idempotency-Key: withdraw to their UPI (simulated); 201 with the new statement |
| POST | `/api/v1/bookings/{id}/acceptance` | the professional accepts a paid booking |
| POST | `/api/v1/bookings/{id}/decline` | the professional declines a new booking: `{outcome, booking, refunds, totalRefunded}`, where `outcome` is HANDED_ON (offered to another professional), WITHDRAWN (nobody free: refunded in full) or UNCHANGED |
| POST | `/api/v1/bookings/{id}/release` | "Can't make it": the professional gives up a booking, accepted or not, until a visit starts (`VISIT_STARTED`); same answer as decline |
| GET | `/api/v1/events` | any signed-in account: a live stream (`text/event-stream`) that says when one of their bookings or jobs changed; see *Live updates* |
| POST | `/api/v1/bookings/{id}/occurrences/{occurrenceId}/start` | `{"code"}`: the customer's 4-digit start code; needs the before photos (see *Visit photos*) |
| POST | `/api/v1/bookings/{id}/occurrences/{occurrenceId}/complete` | needs the after photos |
| POST | `/api/v1/bookings/{id}/occurrences/{occurrenceId}/photos?kind=` | a before or after photo (see *Visit photos*) |
| DELETE | `/api/v1/bookings/{id}/occurrences/{occurrenceId}/photos/{photoId}` | retake: remove one in its phase |
| GET | `/api/v1/bookings/{id}/occurrences/{occurrenceId}/photos` | the visit's photos, with signed links |
| GET | `/api/v1/visit-photos/{photoId}?expires=&signature=` | the picture, through a signed link |
| PUT | `/api/v1/maids/{id}/schedule` | `{"days","from","to","services":{"CLEANING":449}}`: their hours, services, prices |

Errors are RFC 7807 problem documents. Clients branch on the status, the `code` (every 401, 403 and 409 has one)
and, for a 400, the field names, never on the wording. **400** means bad input: a missing field, end ≤ start, a
scheduled start in the past, an unknown enum or a missing header. A 400 about particular fields carries
`errors: {field: message}`, one entry per wrong field; one about the request as a whole (end before start) has
only `detail`. A path that could be read two ways (`;` parameters, encoded `/`, `\` or `.`, `//`, `.` or `..` segments) is
refused with 400 `BAD_PATH` before any routing. **404** means an unknown maid, booking, occurrence or payment. **409**
covers a taken or out-of-hours slot (with `unavailableSlots`), an expired hold, a wrong status (paying a cancelled
visit, cancelling twice or after the visit started) and a reused Idempotency-Key. Every 409 carries a stable `code`
for clients to branch on: `SLOT_UNAVAILABLE`, `HOLD_EXPIRED`, `ALREADY_CANCELLED`, `ALREADY_STARTED`, `ALREADY_ENDED`,
`ALREADY_PAID`, `NOTHING_TO_CANCEL`, `IDEMPOTENCY_CONFLICT` (the key was used for a different request) and
`IDEMPOTENCY_IN_PROGRESS` (the first request with that key is still running: retry shortly), and for the partner app `NOT_PAID`, `NOT_ACCEPTABLE`,
`ALREADY_ACCEPTED`, `NOT_ACCEPTED`, `WRONG_START_CODE`, `TOO_EARLY`, `NOT_STARTED` and `MOBILE_TAKEN` (onboarding with
a mobile another professional uses), `RULES_CHANGED` (another admin published a rule set first, or after the version the draft names as `baseVersion`), and for the balance
`PAYMENT_DECLINED` (a top-up's UPI or card was declined), `ALREADY_REFERRED` and `NOT_NEW_CUSTOMER`. **502** means
the gateway refused a refund.

**401** means no valid sign-in (`SIGN_IN_REQUIRED`, `TOKEN_INVALID`, `SESSION_ENDED`, `ACCOUNT_INACTIVE`). **403**
means signed in but not allowed: the wrong role for the route, someone else's booking or jobs (`NOT_YOURS`), or a
suspended account or professional (`ACCOUNT_SUSPENDED`, `PARTNER_SUSPENDED`), or a sensitive request from a phone
that failed the device check while its action is in `block` mode (`DEVICE_CHECK_FAILED`, see *Device integrity*). **429** means too many sign-in codes,
with a `Retry-After` header and `retryAfterSeconds` in the body. A wrong, used or expired code is a 409 (`OTP_WRONG`,
`OTP_USED`, `OTP_EXPIRED`, `OTP_TOO_MANY_ATTEMPTS`).

### Accounts and sign-in

- **One sign-in for every role.** `POST /auth/code` with a role (`CUSTOMER`, `PARTNER`, `ADMIN`) and a mobile
  number, then `POST /auth/verify` with the code. A customer or partner account is made on first sign-in: any number
  can sign up as a professional and then applies (a suspended professional's number gets 403). Admin accounts come only from
  `auth.admin-mobiles` (default 9000000099), created at start-up.
- **Codes.** Six digits, valid 5 minutes, 5 tries; another code after 30 seconds, at most 5 an hour per number. In
  the `dev` profile no SMS is sent: the code is always `auth.fixed-code` (123456) and the log shows it with the
  number masked. Only a hash of the code is stored.
- **Tokens.** The answer's `token` is a signed JWT (HS256, 30 days); send it as `Authorization: Bearer …`. Every
  request checks that its session is still open, so signing out, or an admin suspending or deleting the account,
  takes effect at once.
- **Sessions.** The token carries a random 256-bit secret (`sid`); the server stores only its SHA-256
  (`Session.idFor`), never the secret or the token, so a copy of the sessions table can't be used to sign in. A
  session lasts `auth.session-valid-days` (30) from sign-in; using it doesn't extend it. Its last use is recorded at
  most every 5 minutes. Sign-out, suspension and account deletion revoke it, and a revocation can't be undone by a
  later save. `SessionSweeper` deletes revoked and expired sessions every `auth.session-sweep-minutes` (60; 0 stops
  it).
  - With `postgres` they live in the `sessions` table (V14: `token_hash`, `account_id`, `role`, `created_at`,
    `expires_at`, `last_seen_at`, `revoked`, `revoked_at`; indexed by account and by expiry), so they survive a
    restart and work on every server on the database. V14 hashed the sessions stored before it in place, so tokens
    already issued kept working. V15 added the phone each session is on (see *Devices and device integrity*).
  - Each session also keeps what the app said about the phone it signed in on, refreshed with its last use.
  - In memory (no `postgres`) they are lost on restart and known only to the one server.
  - If one database lookup per request becomes too much, the same `SessionRepository` port can be backed by Redis
    (the hash as key, a TTL at the expiry) without touching the rest.
- **Who may call what.** Every API handler carries an `@Access` rule (`PUBLIC`, `OPTIONAL`, `SIGNED_IN`,
  `CUSTOMER`, `PARTNER`, `ADMIN`), read from the handler Spring actually chose, never from the URL text. A handler
  without one is refused (`NO_ACCESS_RULE`), and `AccessRulesTest` fails the build if any handler lacks one.
  Searching and reading professionals is public. Customers book, pay and cancel their own bookings, and the server
  takes `customerId` from the token. Professionals see and act on their own jobs, earnings and schedule. Admins may
  read everything (a customer's or partner's routes on GET only) and onboard professionals.
- **Deleting an account.** `GET /me/deletion` lists what will be removed and kept, and blockers: upcoming paid visits
  (`UPCOMING_VISITS`), a professional's earnings not yet withdrawn (`UNPAID_EARNINGS`) or being the last admin
  (`LAST_ADMIN`). `DELETE /me` needs `{"confirm":"DELETE"}`. It removes
  the name, email and number, strips the customer's details from their bookings, or retires the professional
  (unlisted, name replaced, number and bio removed), and ends every session. Bookings and payments stay, without
  personal details, for accounting.
- **Audit log.** Sign-ins, account changes and deletions, bookings, payments, cancellations and the professionals'
  actions are recorded with who did them and when.

### Cities and addresses

The service works anywhere in India. The apps' contract is `docs/PAN_INDIA.md` in `../maid-on-demand`.

- **Cities.** A fixed catalogue of 30 cities (`domain/location/Cities`, kept identical to `Cities.kt` in the apps),
  each with an id (`bengaluru`), name, state, aliases (`Bangalore`), pincode prefixes (`560`, `562`) and a centre. A
  city is **served** when it has at least one approved professional. `GET /cities/match` finds a place's city by name
  or alias (case and punctuation ignored), then by the pincode's first three digits, then by the nearest centre
  within 40 km (haversine); otherwise 404 `CITY_UNKNOWN`.
- **Professionals** have a `city` (an id) and an area (`locality`, free text); they take jobs anywhere in their
  city. Responses carry `city` and `cityName`. Records stored before cities existed read as Bengaluru.
- **Search.** With `city`, search and the day search return everyone in the city, those from `locality` first.
  Without `city`, `locality` is required and matched exactly, as before.
- **Waitlist.** Anywhere else, the apps offer *Notify me*: `POST /waitlist` stores the city as typed (and the
  catalogue city it matches, if any), an optional pincode and number; the same number asking again for the same city
  counts once. The admin dashboard's `waitlist` lists `{"cityId","city","count"}`, most asked first. Audited as
  `WAITLIST_JOINED`.
- **Saved addresses.** A customer keeps up to 10: `{"id","label","name","house","street","area","landmark","city",
  "pincode","lat","lng","title","subtitle"}`. `label` is HOME, WORK or OTHER (OTHER if left out); `name` is the
  customer's own name for it (optional, up to 30 characters); `house`, `area` and a 6-digit `pincode` not
  starting with 0 are required; `city` must be a catalogue id and, when left out, is found from the pincode or
  location (it stays null for a place outside the list). `title` (*Home*, *Work*, or the name) and `subtitle` (one
  line) are ready to show. A bad address is a 400 with `errors: {field: message}` for every wrong field; the
  `detail` is the first message.
- **Places.** `POST /places/resolve` takes what the device's geocoder found under the map pin and answers with our
  city for it (name or alias, then pincode, then nearest centre), whether it is served, a `title` and `subtitle`, and a
  `notice` sentence when we aren't there yet (`cityId` null outside the list). Changes are audited (`ADDRESS_ADDED`, `ADDRESS_CHANGED`,
  `ADDRESS_REMOVED`) and deleting the account removes them.

### Serving the Maid on Demand app

The mobile app's contract, added for it and useful to any client:

- **Holds expire.** A one-off booking holds its slot unpaid for 10 minutes (`booking.hold-minutes`), shown as
  `holdExpiresAt`. After that the slot is free for others at once and the booking reads `EXPIRED`; paying it is a 409
  `HOLD_EXPIRED`. A charge that started inside the hold still confirms if nobody has taken the slot meanwhile;
  otherwise it is refunded in full. Recurring series have no hold limit (they're paid visit by visit).
- **Safe retries.** `POST /bookings` and `POST /bookings/{id}/cancellations` accept an optional `Idempotency-Key`,
  like payments: a repeat of the same request returns the first result with `200` and `Idempotent-Replayed: true`
  (the same booking, the same refunds); a different request with the same key is a 409.
- **Visit grid.** The day endpoints offer visits on the grid the rule set gives (version 1: 60 minutes, on the hour
  from 07:00 to 21:00 in the maid's zone, at least 30 minutes ahead, for today and the next 6 days).
- **Per-service prices.** A maid can charge a different hourly rate per service (`serviceRates`), plus profile fields
  (`bio`, `languages`, `experienceYears`, `reviewCount`). Bookings return `maidName`, `locality`, the optional
  `customer` (name, 10-digit mobile, address), the `latestPayment` and `totalRefunded`.
- **No cancelling once a visit has started** (`ALREADY_STARTED`), by the clock or because the professional has
  started it.

### The server-driven customer app

The customer app shows what the server sends: words, prices, ratings, photos, which services exist, when Instant is
open, how a bill adds up, who comes and whether an address is good. The contract is `docs/SERVER_DRIVEN_API.md` in
`../maid-on-demand`.

- **Content as data.** `src/main/resources/content/catalogue.json` holds the categories and the 19 services (tasks):
  each with the skill a professional needs, its lengths with a price and MRP in rupees before GST, a seeded rating and
  count, summary, included and excluded lists, three steps, FAQs, the three services often added with it, a photo
  under `/media/` and an optional badge. It also has a price factor per city (the ten metros 1.0, anywhere else 0.9;
  prices round to the whole rupee), the home screen's *Popular* section and how each skill is named and pictured
  (for bookings made before the cart). `content/copy/customer.en.json` is the app's whole word list, sent as `copy`
  by the bootstrap call; `version` is a hash of the words and the settings (`app.map.*`, `cart.*` in
  `application.yml`), so it changes whenever either does.
- **Media.** Photos live in `src/main/resources/static/media/` and are served at `/media/**` without sign-in, with
  `Cache-Control: max-age=86400, public`.
- **Optional sign-in.** `/app/**`, `/catalogue`, `/places/**`, `/cart/quote` and `/cart/slots` work without a token.
  With a valid token they add the caller's own data (the address header, the Money badge); a token that is no longer
  valid is ignored there rather than refused, so the home screen never fails on a stale session. `/cart/bookings` is
  for customers.
- **Home.** The header is the chosen saved address (title and one line), or the city. `wallet.badge` is the Money
  balance when above zero; `gift.badge` is the referral reward. Instant is open in service hours (the slot rules'
  first start to last end) when someone in the city is free now. Trust figures are real: the city's average rating,
  its number of professionals, and the number of cities served. A city without professionals gets a `notice`
  (*Notify me*) and no sections.
- **Cart and bill.** The app keeps `items: [{serviceId, minutes}]`. The server checks every line (known service, an
  allowed length, no service twice: 400 with `errors` such as `items[1].minutes`) and the limits (`cart.max-items` 8,
  `cart.max-minutes` 240, shown as `problem`). The bill is the items at the city's prices, plus the professional
  service fee (`pricing.serviceFee` in the rule set, ₹5), plus the busy-time surcharge when the visit starts in a busy
  window (a picked time, or when the professional arrives for Instant), plus GST on all of that (the rule set's `gstPercent`, shown as *GST & service fees*), plus the tip. Unlike
  the single-visit prices above, cart prices are before GST and the GST is a line of its own. Savings are the MRP
  total less the item total.
- **Times.** The visit lasts the items' minutes added up, rounded up to 30. A time is offered only when at least one
  professional in the city with every skill the items need is free for the whole visit; times come from the slot
  grid, grouped by day (*Today*, *Tomorrow*, *Wed, 6 Jan*, in IST) and by *Morning* (before 12), *Afternoon* (before
  5 pm) and *Evening*, each with its surcharge as a tag (`+₹20`). Instant starts when the professional arrives: now,
  rounded up to 5 minutes, plus the arrival window; the professional must be free from now until the visit ends, and it
  all has to fit in service hours.
- **Booking.** The server picks one professional: approved, in the address's city, with every skill, free for the
  whole visit; the address's area first, then the best rated, then whoever has the fewest visits that day. Each is
  tried under their lock, so two customers can't get the same time. The booking is an ordinary booking (held unpaid
  for 10 minutes, paid with `POST /bookings/{id}/payments`, accepted or declined by the professional, started with the
  code, cancelled with the usual refunds) whose price is the cart's total; the commission and payout work on that
  amount. It keeps its `tasks` (`service` is the first task's skill, for older clients). 409 `NO_PROFESSIONAL` when
  nobody can take it; 409 `INSTANT_UNAVAILABLE` for Instant outside service hours; 400 `errors.start` for a time too
  soon or outside service hours.
- **Peak pricing** is the rule set's busy-time surcharges: automatic for scheduled and Instant visits alike, shown on
  each time it applies to (`+₹20`), in Instant's caption (`+₹20 busy time`) and as a line of the bill, and published like every other rule (the admin portal's *Prices and rules* page edits them).
- **Boost.** When nobody can take a time in their usual hours, but someone who is *open to boosts* is free then
  (within service hours), the time is still offered, tagged `Boost +₹100`, and `boostNote` on the slots says what
  that means; Instant says so in its caption (`boosted: true`). The quote for such a time adds a *Boost* line and
  `boostPaise`, and booking it needs `"boost": true` (409 `BOOST_NEEDED` otherwise, e.g. when the last professional
  in their usual hours was taken after the quote: the app then shows the new total and the customer pays again).
  One rule (`CartTimes.reach`) decides this for slots, Instant, the quote and the booking, so they can't disagree.
  A boost never moves another booking: a professional already booked then is never asked. The amount is the rule
  set's `pricing.boost` (₹100; 0 turns boosts off); it carries no GST and no commission, goes to the professional in
  full, moves with the booking if it is handed on (to anyone open to boosts), and like a tip is refunded in full on
  any cancellation and when nobody accepts. A professional chooses it with `openToBoosts` on their schedule
  (`PUT /maids/{id}/schedule`; left out, it stays as it is); only they and admins see the choice. Jobs, the
  statement and earnings carry `boost` per visit.
- **Coupons.** `coupon` on the quote names a code. The server checks it (live now, switched on, the smallest order,
  first visit only, uses per customer) and says why not in `promo.couponProblem`; when it applies, the discount comes
  off the services before GST (never more than the services, and the visit always costs at least ₹1), shown as a
  *Coupon CODE* line. A percent rounds down to whole rupees and stops at `maxDiscount`. On a weekly booking it covers
  the first visit. Uses are counted from the customer's bookings, so a cancelled visit or a lapsed hold gives the use
  back. Booking with a coupon the quote didn't accept is refused with 400 `errors.coupon`. Two are seeded in dev:
  WELCOME50 (50% off up to ₹150, first visit) and CLEAN100 (₹100 off orders of ₹499 or more, 3 per customer).
- **The Pass.** A customer buys a Pass (rule set `pass`: ₹165 for 3 visits of up to 60 minutes within 30 days, on
  sale or not) with UPI, card or their balance, once per key. One at a time. `usePass` takes a visit's services off
  the bill (GST on them too); it can't be used with a coupon (`errors.usePass`). Visits left are counted from the
  bookings that used it, never stored, so a cancelled visit gives its visit back.
- **Who pays a discount.** The platform. A visit's `discount` (kind, code, label and the GST-inclusive amount) stays
  on it, and while the visit is paid the professional's payout is worked out on what the customer paid plus the
  discount, so a coupon or Pass never costs them anything.
- **Weekly.** `repeat` (1, 2, 4 or 8) books that many visits at the same time a week apart, for a picked time only.
  Every visit must have the same professional free; the quote prices them all (`N weekly visits`, the coupon on the
  first, the Pass on as many as it has left) and `repeat.label` says when (*Every Tuesday at 10:00 am, 4 visits*).
  They are held together and paid at checkout, one charge per visit.
- **Display.** Booking responses carry `tasks: [{serviceId, name, minutes}]` (one task from `service` for older
  bookings) and `display: {title, subtitle, whenLabel, statusLabel, image}`; the partner app's jobs carry `tasks`.

### App updates

Each app asks at start, and when it comes back on screen (at most every four hours), whether its build is current:
`GET /api/v1/app/version?app=customer&platform=android&version=1.0&build=1`. The answer is from `application.yml`,
one entry per app and platform:

```yaml
app-versions:
  customer:
    android: { latest-version: "1.4", latest-build: 14, minimum-build: 10, release-notes: "Pay by card or UPI." }
    ios:     { latest-version: "1.0", latest-build: 1, minimum-build: 1 }
  partner:
    android: { latest-version: "1.0", latest-build: 1, minimum-build: 1 }
    ios:     { latest-version: "1.0", latest-build: 1, minimum-build: 1 }
```

- `build` below `minimum-build`: `HARD`. The app shows a page that blocks it until it is updated.
- `build` below `latest-build`: `SOFT`. The app shows a sheet with Later and Update. Later hides it until a newer
  release.
- Otherwise `NONE`.

`store-url` defaults to the app's Google Play page or the App Store; set it once the apps are listed. The defaults
(1.0, build 1, minimum 1) never ask for an update. The server won't start with a bad entry: a blank version, a build
below 1, or a minimum above the latest. Customer answers carry the words `update.soft.*`/`update.hard.*` from
`customer.en.json` (with `{version}`); partner answers have `title` and `message` null, as the partner app's words
are its own. An unknown `app` or `platform`, or a missing or negative `build`, is a 400. `version` is only for logs.

To try it, start the server with a newer release, e.g.
`./mvnw spring-boot:run -Dspring-boot.run.profiles=dev -Dspring-boot.run.arguments=--app-versions.customer.android.latest-build=2`
(SOFT for a build-1 app); add `--app-versions.customer.android.minimum-build=2` for HARD. The apps' developer menus can also pretend either; see the
Maid on Demand README.

### Prices and rules

Prices, busy-time surcharges, tips, the visit grid, refunds and the platform's commission are one versioned
**rule set**, stored in the database (`rule_sets`). An admin publishes a new version with a time it takes effect
from; versions are never edited. The admin portal's *Prices and rules* page edits one group at a time and
publishes the result with `baseVersion`, the newest version it started from: if someone published since, the
server refuses it (409 `RULES_CHANGED`) rather than let the second change quietly undo the first. `baseVersion` left
out skips the check, for scripts that publish a whole rule set. Every booking records the version it was priced under (`ruleVersion`), and its
refunds and the professional's payout follow that version, so a later change never alters a booking already made.

- **Version 1** (seeded on first start from `booking.min-lead-minutes`, `cancellation.*` and
  `partner.commission-percent`): visits of 30, 60, 90 or 120 minutes; prices include 5% GST; a ₹20 *Weekend morning*
  surcharge on Saturday and Sunday from 08:00 to 11:00; suggested tips ₹20, ₹30, ₹50 (at most ₹500); visits start every
  60 minutes from 07:00 to 21:00, at least 30 minutes ahead, up to 7 days ahead, and the professional arrives within
  30 minutes of the start; refunds are 100% with 24 hours' notice, 50% with 2 hours', then nothing; commission 20%.
- **All-inclusive prices.** Price = the professional's rate for the service + the surcharge + the tip. GST is inside
  the rate and surcharge (`gstIncluded` = taxed × 5 / 105), never added on top. When surcharges overlap, the largest
  applies; they don't add up.
- **Tips** are whole rupees, go to the professional in full, carry no GST and no commission, and are always refunded
  when a visit is cancelled, whatever the notice. A **boost** (see *Cart and bill*) is treated the same way.
- **Quotes.** `POST /quotes` prices one visit without booking it: the bill's lines (`VISIT`, `SURCHARGE`, `TIP`), the
  total, the GST inside it, the arrival window, each refund deadline with its amount, the policy as a sentence, and the
  tip options and durations checkout can offer. Day slots carry their `surcharge` and `surchargeLabel`, and the day's
  `ruleVersion`.
- **Refund preview.** `GET /bookings/{id}/cancellations/preview` answers exactly as the cancellation would (same
  body, same refusals) without cancelling anything, so an app can show the refund before the customer confirms.
- **Payouts** with a tip: the tip is kept whole and refunds give the tip back first; the rest is
  (paid − refunded) × (100 − commission) / 100.

### The balance

Each customer has an in-app balance (*Money* in the apps), kept as an append-only ledger (`ledger_entries`): the
balance is the sum of the account's entries, worked out on every read and never stored. Every entry has a reference
(`topup:<key>`, `pay:<key>`, `refund:<key>`, …) that is unique per account, so a repeated top-up, payment or refund
is refused by the database, not just by the code. The limits are part of the rule set (`wallet`), versioned like
the rest.

- **Two buckets.** *Cash* is money the customer added or got back; it never expires. *Bonus* is what the platform
  gave (top-up extra, referral rewards); it expires 15 days after it was given and is spent first, soonest-expiring
  first. `nextExpiry` says how much expires next and when.
- **Top-ups** are whole rupees from ₹100 to ₹10,000, paid with UPI or a card through the same mock gateway (simulated
  instruments only). Chips offer ₹250, ₹500 and ₹1,000; from ₹250 a top-up earns 5% extra as bonus.
- **Paying from the balance.** `method: BALANCE` takes bonus first (up to 100% of the price, a rule-set limit),
  then cash. A balance that can't cover the price declines the payment ("Not enough balance: ₹262.50 available for
  ₹600.00") and the hold stays, so the customer can pay another way. The balance paid from is always the booking
  customer's, whatever the client sends.
- **Refunds.** A booking paid from the balance is refunded to it: cash first, up to what cash paid, the rest as
  bonus with a fresh 15 days. A card or UPI payment is refunded to the card or UPI unless the cancellation asks for
  `"refundTo": "BALANCE"`, which credits the balance at once; the payment records where it went (`refundedTo`).
- **Referrals.** A customer's 6-character code unlocks after their first confirmed visit. A new customer (no paid
  visit yet) may use one code: ₹50 bonus at once. The friend who shared it gets ₹100 bonus when that customer's
  first visit is completed. Own codes and second codes are refused.
- **Adjustments.** Admins can add to or take from either bucket, with a 3 to 200 character note saying why; never
  below zero; every adjustment is in the audit log (`WALLET_ADJUSTED`).

### Serving the partner app

The professionals' own app (cleaners, cooks, dishwashers: "maids" in the code) works the same bookings:

- **Sign-in by code**, with the role `PARTNER` (see *Accounts and sign-in*). The answer's `account.professional` is
  the professional, with their number. A professional's `mobile` is shown only to themselves and to admins. The nine
  Bengaluru demo professionals are 9000000001 (Asha) to 9000000009 (Geetha), in the order of `DemoMaids`; the 21 in
  other cities are 9000000201 to 9000000221 (`DemoMaids.otherCities()`).
- **Jobs** are visits that are paid (`CONFIRMED`), or cancelled after being paid (even if refunded since). Unpaid
  and expired holds are not jobs. Each job carries the customer's name, mobile and address and its `payout`.
- **Accept or decline, per booking.** New bookings are `partnerDecision: PENDING`. Accepting needs at least one paid
  visit (`NOT_PAID`) and isn't possible once declined or cancelled (`NOT_ACCEPTABLE`). An accepted booking can't be
  declined (`ALREADY_ACCEPTED`); the professional uses *Can't make it* (`/release`) instead. Partner answers never
  carry the customer's `startCode`: the customer reads it out at the door.
- **Hand-on, not cancel.** When a professional declines, gives up, or doesn't answer within the rule set's
  `acceptWithinMinutes` (15 by default), `Dispatcher` offers the booking to someone else: listed, in the same city,
  offering every service in it, free for every visit to come, and not someone who already passed it on. They are
  ranked like the cart's own pick (near the customer, then rating, then fewest visits that day). The booking goes
  back to `PENDING` with the new professional, the same price and the same start code, and the customer's
  `display.note` says what happened ("Asha couldn't take it, so we've asked Lakshmi."). If nobody can take it, the
  booking is withdrawn: `DECLINED`, every visit that hasn't started cancelled, refunded **in full** whatever the
  notice. A booking with no answer and nobody else free stays with its professional until its first visit is
  `acceptWithinMinutes` away. `UnansweredJobSweeper` checks every `dispatch.sweep-seconds` (60; 0 turns it off).
  Each move is audited (`BOOKING_HANDED_ON`, `BOOKING_WITHDRAWN`). Once handed on, the booking no longer appears
  in the old professional's jobs, and the decline answer leaves `booking` out.
- **Live updates.** `GET /events` is a server-sent-events stream for the signed-in account: `event: ready` on
  connect, then `event: booking` with `data: {"id": "…"}` whenever a booking of theirs changes (customer: their
  bookings; professional: their jobs, including one just handed away from them). Events carry ids only; the app
  reloads through the normal, access-checked API. A comment line every 20 seconds keeps proxies from closing it;
  the server ends a stream after 30 minutes and the app reconnects. The apps hold the stream only while on screen.
  It is server-sent events rather than a WebSocket because the traffic is one way (the app's own actions are
  ordinary HTTP calls), it is plain HTTP through any proxy, and the same `Bearer` token and `@Access` checks apply.
- **Start with the customer's code.** Every booking has a 4-digit `startCode`, which the customer reads out at the
  door. Starting a visit needs an accepted booking (`NOT_ACCEPTED`), a paid visit (`NOT_PAID`), the right code
  (`WRONG_START_CODE`) and the time to be between 15 minutes before the slot and its end (`TOO_EARLY`,
  `ALREADY_ENDED`). Once the professional has said "I've arrived" there is no lower limit: the customer giving the
  code agrees to the early start. The slot stays as booked. The visit's `visitStatus` goes `SCHEDULED → IN_PROGRESS → COMPLETED` (with `startedAt`,
  `completedAt`); completing one that hasn't started is `NOT_STARTED`. Start and complete are safe to repeat.
- **Earnings.** The platform keeps the commission of the booking's rule set (20% in version 1). A visit's payout is
  (paid − refunded) × (100 − commission) / 100, to 2 decimals, plus any tip kept in full. Earnings count completed visits, plus cancelled ones
  where the customer paid a late-cancellation fee that wasn't refunded. `from`/`to` are inclusive dates in Asia/Kolkata
  (`booking.market-zone`), by default 30 days back to 7 days ahead.
- **Joining.** A new number signs in with the role `PARTNER` and gets an account with no professional yet
  (`stage: NOT_APPLIED` at `GET /partners/me`). `POST /partners/applications` creates the professional, unlisted and
  `APPLIED` (name 2–60 letters, a gender, a `city` from the list (Bengaluru if left out), an area of 2–60
  characters in it, 0–60 years, a schedule as below). An area another professional in the city already works from
  takes their spelling ("baner" becomes "Baner"). Admins approve or reject it in the portal; a rejected application can be fixed and sent again, which puts
  it back to `APPLIED`. The reviewer's reason comes back as `note`. Only `APPROVED` professionals are listed and get jobs.
- **Payouts.** Earnings are the visits and kept fees above, all time; withdrawals are debits in the ledger account
  `payouts:<maidId>`, so `available = earned − paidOut`. A withdrawal is at least ₹100 unless it takes everything
  that's left, is safe to repeat with the same Idempotency-Key, and is simulated: no money moves (`PAYOUT_SENT` in
  the audit log).
- **Hours, services and prices.** `PUT /maids/{id}/schedule` sets one weekly window (on the hour or half hour;
  `to` may be 23:59), the services offered and the price of a 60-minute visit for each; the base hourly rate becomes
  the lowest price. Bookings already made stay as they are.

## Step 8: finishing features

Endpoints, error codes and settings added in step 8. Customer words live in `content/copy/customer.en.json`.

### Help, reports and refunds

#### Policy (application.yml `support.*`, `SupportConfig.SupportProperties` → `SupportPolicy`)


| Key | Default | Meaning |
|---|---|---|
| `support.report-hours` | 24 | A problem can be reported until this many hours after the visit ends (`completedAt`, else the slot end). |
| `support.damage-cover-rupees` | 6000 | Damage cover per booking, across its visits. Not on bookings made with a coupon. |
| `support.instant-refunds` | 2 | Instant refunds a customer gets in the window below. After that, an instant kind waits for the support team. |
| `support.instant-refund-days` | 90 | That window. |
| `support.refund-days` | 7 | When a refund to the original method (UPI or card) is expected to arrive. Money refunds arrive at once. |
| `support.max-credits-rupees` | 10000 | The most Money credits for one report. |

#### Endpoints


Customer endpoints use `@Access(CUSTOMER)`. A customer only ever sees their own bookings and cases (`Ownership.booking`). Admins may GET these.

- `GET /api/v1/help` (PUBLIC) returns `{ topics: [{ id, title, questions: [{ question, answer }] }] }` from `content/help.json`. The placeholders `{reportHours}`, `{damageCover}` and `{refundDays}` are filled in from the policy.
- `GET /api/v1/support` returns `{ cases, refunds, recent, policy, instantRefunds }`:
  - `cases`: the customer's reports, newest first.
  - `refunds`: every refund line with where it is: payments refunded on cancellation or after a report, plus Money credits from support.
  - `recent`: paid visits that can still be reported.
  - `instantRefunds`: whether an instant kind would be refunded at once now.
- `GET /api/v1/bookings/{id}/support` returns `{ cases, visits, instantRefunds, policy }`. `visits` lists each visit that can be reported now, with the kinds still allowed (`options`).
- `POST /api/v1/bookings/{id}/support`
  - Body: `{ occurrenceId?, kind, description?, claimAmount?, refundTo? }`. `Idempotency-Key` is optional.
  - Returns 201 with the case. A replay returns 200 with `Idempotent-Replayed: true`.
  - `kind` is one of `NO_SHOW | DIFFERENT_WORK | NOT_FINISHED | QUALITY | DAMAGE`.
  - The first three are refunded in full at once, to `refundTo` (`ORIGINAL` or `BALANCE`), while the customer has instant refunds left.
- `GET /api/v1/admin/support?status=OPEN|RESOLVED|REJECTED` (ADMIN) returns `[{ report, customerName, customerMobile, professionalName, paid, refundable, visitValue, damageLeft }]`. Open reports come first, then newest first.
- `POST /api/v1/admin/support/{caseId}/decision` (ADMIN)
  - Body: `{ outcome, amount?, refundTo?, note? }`.
  - `outcome` is `REFUND | CREDITS | REPEAT_VISIT | DAMAGE_COVER | NONE`:
    - REFUND: full or part, to the original method or to Money. `amount` null means a full refund. `refundTo` null means where the customer asked.
    - CREDITS: Money credits, bounded by `max-credits-rupees`.
    - REPEAT_VISIT: Money credits for the visit's full value.
    - DAMAGE_COVER: damage reports only. `amount` null means the claim, within the cover left.
    - NONE: turns the report down and needs a note.
  - Every decision is audited as `SUPPORT_SETTLED` (case, outcome, amount). A report is audited as `SUPPORT_REPORTED` (case, kind). Both appear in the portal's Activity page.

#### Error codes (409 with `code`, unless noted)


| Code | When |
|---|---|
| `NOT_REPORTABLE` | Any of these: the visit isn't paid; a NO_SHOW is reported before start + the arrival window, or after the visit started; a QUALITY complaint is made before the visit is done; any other kind while the visit is still SCHEDULED. |
| `TOO_LATE_TO_REPORT` | More than `report-hours` after the visit ended. |
| `ALREADY_REPORTED` | Each visit allows one report about the work and one damage claim. Rejected reports count. |
| `ALREADY_REFUNDED` | A report about the work when the visit's payment is already refunded. |
| `DAMAGE_NOT_COVERED` | The booking used a coupon, or no cover is left. |
| `CASE_CLOSED` | A decision on a report that is no longer open. |
| `IDEMPOTENCY_CONFLICT` | The same key was used for a different booking or kind. |
| 400 `errors.{field}` | `kind`, `description` (10–1000 characters, except NO_SHOW), `claimAmount` (DAMAGE, ₹1 up to the cover), `outcome`, `note`. |
| 403 `NOT_YOURS` / 404 | Another customer's booking, or an unknown one. |

### Changing a booking: reschedule, a visit we couldn't serve, on the way, more time

#### Endpoints (all under `/api/v1`)


| Who | Method and path | Body | Answer |
|---|---|---|---|
| booking's customer, its professional, admin | `GET /bookings/{id}/changes` | | `View` (below). A professional gets `progress` and `extension` (no options) only; `reschedule` and `recovery` are null for them |
| customer | `GET /bookings/{id}/occurrences/{occ}/reschedule/times` | | `{occurrenceId, days:[cart DayView], note}`: the cart's slot shape |
| customer | `GET /bookings/{id}/occurrences/{occ}/reschedule/quote?start=ISO` | | `{start, when, price, difference, differenceLabel, payNeeded, sameProfessional, note}` |
| customer | `POST /bookings/{id}/occurrences/{occ}/reschedule` | `{start, method?, details?}` + `Idempotency-Key` (required) | 200 `BookingResponse`; a repeat is 200 + `Idempotent-Replayed: true` |
| professional | `POST /bookings/{id}/occurrences/{occ}/on-the-way` | `{lat, lng, accuracyMeters?, mocked?}` (optional) | partner `View` |
| professional | `POST /bookings/{id}/occurrences/{occ}/arrived` | `{lat, lng, accuracyMeters?, mocked?}` (see *A genuine arrival*) | partner `View` |
| customer | `POST /bookings/{id}/occurrences/{occ}/extensions` | `{minutes, method, details}` + `Idempotency-Key` (required) | 201 `View`; a repeat is 200 + `Idempotent-Replayed` |
| professional | `POST /bookings/{id}/extensions/{extId}/acceptance` | | partner `View` |
| professional | `POST /bookings/{id}/extensions/{extId}/decline` | | partner `View` |
| customer | `GET /bookings/{id}/recovery/times` | | `{days, note}` |
| customer | `POST /bookings/{id}/recovery` | `{choice: NEW_TIME\|REFUND\|CREDITS, start?}` | `View` |
| admin | `POST /admin/bookings/{id}/company-cancellation` | `{reason}` (required) | `{booking, recovery}` |

`View = {progress:[{occurrenceId, step: ON_THE_WAY|ARRIVED, label, onTheWayAt, arrivedAt}], reschedule:{occurrenceId, allowed, reason, deadline, moved}|null, extension:{occurrenceId, allowed, reason, options:[{minutes, amount, label}], latest:{id, minutes, amount, status, requestedAt, label}|null}|null, recovery:{id, cause, title, message, amount, chooseBy, choices:[{choice, title, detail}], chosen, chosenLabel, newBookingId}|null}`.

Access: every handler has an `@Access` level (`AccessRulesTest` passes), and every one calls `Ownership.booking`, so only the booking's customer, its current professional and admins get in (403 `NOT_YOURS` otherwise).

#### Error codes (409 unless stated)


- Moving a visit: `RESCHEDULE_CLOSED` (inside the notice), `RESCHEDULE_LIMIT`, `ALREADY_CANCELLED`, `VISIT_STARTED`, `NOT_PAID`, `SLOT_TAKEN` (taken meanwhile, or nobody can come), `PAYMENT_DECLINED`. 400 with `errors.start` (not a time on offer) or `errors.method` (it costs more: say how to pay).
- On the way / arrived: `TOO_EARLY` ("You can say you're on your way from …"), `NOT_ACCEPTED`, `NOT_PAID`, `VISIT_STARTED`, `ALREADY_ENDED`, `ALREADY_CANCELLED`, and `MOCK_LOCATION` / `TOO_FAR_TO_ARRIVE` / `LOCATION_NEEDED` (see *A genuine arrival*).
- More time: `EXTENSION_UNAVAILABLE` (not under way, the professional is busy after, the most extra time reached, or a request already waiting), `EXTENSION_PENDING` (lost a race with another request; its charge is refunded), `EXTENSION_ANSWERED`, `EXTENSION_LAPSED` (the accept came too late, or the professional is now busy; refunded), `NOT_IN_PROGRESS`, `PAYMENT_DECLINED`. 400 `errors.minutes` / `errors.method`.
- Recovery: `RECOVERY_SETTLED` (a different choice after one was made; the same choice again returns 200), `NO_PROFESSIONAL` (nobody free at the new time), 404 code `NO_CHOICE` (nothing to choose), `NOTHING_TO_CANCEL` (company cancellation with nothing left to cancel). 400 `errors.reason` (company cancellation without one).
- Idempotency: the usual `IDEMPOTENCY_CONFLICT` / `IDEMPOTENCY_IN_PROGRESS`.

App mapping (`ChangeErrors` in `core/changes/HttpBookingChanges.kt`): `SLOT_TAKEN`/`NO_PROFESSIONAL` become `ApiError.SlotUnavailable`, `PAYMENT_DECLINED` becomes `PaymentDeclined`, other 409s become `Invalid(code.lowercase(), server sentence)`, and 403 `NOT_YOURS` becomes `NotFound("Booking")`.

### Following a visit: status and live location

The professional's app sends where they are only between "On my way" and "I've arrived"; the customer sees a stepper
and, while the point is fresh, a pin on the OpenStreetMap map (tile URL from `bootstrap`'s map config) with the
straight-line distance and time away. Code: `application/VisitTracking.java`, `api/TrackingController.java`.

#### Endpoints (all under `/api/v1`)

| Who | Method and path | Body | Answer |
|---|---|---|---|
| the visit's professional | `POST /bookings/{id}/occurrences/{occ}/location` | `{lat, lng, accuracyMeters?, mocked?}` | 204 |
| customer | `GET /me/live-visit` | | `{visit: LiveVisit\|null}`: the visit for Home, nearest the door first |
| booking's customer; admin (steps only) | `GET /bookings/{id}/tracking?occurrenceId=` | | `Tracking`; without `occurrenceId`, the visit that matters now |

`Tracking = {bookingId, occurrenceId, step: WAITING|ASSIGNED|ON_THE_WAY|ARRIVED|IN_PROGRESS|DONE|CANCELLED, title, subtitle, steps:[{key: ACCEPTED|ON_THE_WAY|ARRIVED|STARTED|DONE, label, done, current, at}], home:{lat, lng}|null, professional:{name}, location:{lat, lng, accuracyMeters, recordedAt}|null, live, distanceKm, etaMinutes, refreshSeconds}`.
`LiveVisit = {bookingId, occurrenceId, step, title, subtitle, professional:{name}, startCode, start, more, refreshSeconds}`. Home shows a visit under way, at the door, on the way, or accepted and starting within `soon-minutes`; `startCode` only on the way or at the door; `more` counts the other live visits.

`home` is the booking's `customer.lat/lng`, copied from the saved address's map point when the booking is made (optional on `customer` in `POST /bookings`, both or neither).

#### Privacy

- Only the latest point per visit is kept (`visit_locations`, V13). It is deleted at once on any booking event (arrived, started, finished, cancelled, handed on; `LocationTidier`) and by the sweep when stale (`TrackingSweeper`).
- Only the booking's customer sees it, only while the step is `ON_THE_WAY` for the current professional and the point is younger than `fresh-seconds`. Admins get the steps and words, never the point or the start code; it is in no booking response.

#### Policy (application.yml `tracking.*`, `TrackingProperties` → `TrackingRules`)

`fresh-seconds` 180 (older: `live:false`), `city-kmh` 18 (ETA = distance ÷ speed, rounded up, at least 1 min), `soon-minutes` 120, `refresh-seconds` 10, `sweep-seconds` 30 (0 = off; tests set 0).

#### Live updates

A moving point sends no live event (every event is also a push notification). An open map asks `GET .../tracking` again every `refreshSeconds`; step changes still arrive at once as the booking's usual `booking` event.

#### Error codes

409 `NOT_ON_THE_WAY` (not on the way: before "On my way", after arriving, started, cancelled, ended, or handed on); 400 for missing or out-of-range `lat`/`lng`/`accuracyMeters` (0 to 10000); 403 `NOT_YOURS` for anyone else's booking. App mapping: `Invalid("not_on_the_way", …)`.

### Account deletion, gift cards, ratings and favourites

#### Endpoints (maid-booking)


| Method and path | Access | What it does |
|---|---|---|
| GET /api/v1/me/deletion | SIGNED_IN | Already existed. Now also lists MONEY_BALANCE and PASS_VISITS_LEFT blockers for customers. |
| DELETE /api/v1/me {"confirm":"DELETE"} | SIGNED_IN | Already existed. Refused with 409 DELETION_BLOCKED while any blocker applies. |
| GET /api/v1/gift-cards | CUSTOMER | Returns `{terms:{amounts,validityDays}, cards:[{id,code,amount,purchasedAt,expiresAt,state,redeemedAt}]}`: the cards this customer bought, with their codes. |
| POST /api/v1/gift-cards | CUSTOMER | Takes `{amount, method: UPI\|CARD, details}`. The Idempotency-Key header is required. Answers 201 with the card, or 200 with `Idempotent-Replayed` on a replay. |
| POST /api/v1/gift-cards/redeem {code} | CUSTOMER | Adds the card to Money as CASH. Answers with the wallet (WalletResponse). |
| GET /api/v1/admin/gift-cards | ADMIN | Lists every card sold, showing only the code's last four characters, plus who bought it and who redeemed it. |
| GET /api/v1/bookings/{id}/rating | CUSTOMER | Returns the booking's done visits: canRate, rateBy, stars, tags, comment, plus tagOptions and the maid's id and name. |
| GET /api/v1/me/ratings/pending | CUSTOMER | Returns done visits that are not rated yet and still inside the window, newest first. |
| POST /api/v1/bookings/{id}/occurrences/{occ}/rating {stars,tags,comment} | CUSTOMER | Rates the visit. Answers 201. |
| GET /api/v1/partners/{maidId}/household-ratings | PARTNER | Returns the occurrence ids this professional has already rated the household for. |
| POST /api/v1/bookings/{id}/occurrences/{occ}/household-rating {stars,note} | PARTNER | Rates the household. Answers 201. |
| GET /api/v1/admin/customers/{accountId}/household-ratings | ADMIN | Returns `{customerId, average, count, ratings[]}`. |
| GET /api/v1/me/favourites | CUSTOMER | Lists favourites with rating, ratingLabel, bookable, lastVisit, lastBookingId and lastItems. |
| PUT and DELETE /api/v1/me/favourites/{maidId} | CUSTOMER | Keeps or forgets a professional. Answers with the whole list. |
| POST /api/v1/cart/quote, POST /api/v1/cart/bookings | (as before) | Optional `preferredMaidId` added at the end. The quote gains `preferred:{maidId,name,free,note}`. |

#### Error codes


| Code | Status | Meaning |
|---|---|---|
| ALREADY_RATED | 409 | The visit, or the household for that visit, was already rated. |
| RATING_CLOSED | 409 | More than 7 days have passed since the visit was done. |
| VISIT_NOT_COMPLETED | 409 | The visit isn't done yet. |
| NOT_YOURS | 403 | Someone tried to rate a booking that isn't theirs. |
| NOT_YOUR_PROFESSIONAL | 409 | The customer tried to favourite someone who never had a CONFIRMED or done booking with them. |
| FAVOURITES_FULL | 409 | The customer already has 20 favourites. |
| GIFT_CARD_USED | 409 | The card was already redeemed. |
| GIFT_CARD_EXPIRED | 409 | The card has expired. |
| `code` field error | 400 | Unknown code: "We don't know this code. Check it and try again." This counts as a miss. |
| (rate limit) | 429 | After 5 misses in 60 minutes per account. Includes retryAfterSeconds. |
| MONEY_BALANCE | deletion blocker | Cash left: "Use your ₹X of Money first, or ask support to pay it back to you". Bonus only: "Use your ₹X bonus first, or wait for it to run out". |
| PASS_VISITS_LEFT | deletion blocker | "Use your N Pass visits first, or wait until the Pass ends on d MMM". |
| `tags` field error | 400 | A tag that isn't in the list. |
| `stars` field error | 400 | Stars outside 1 to 5. |
| `comment` or `note` field error | 400 | Over 300 characters. |

### Professionals' papers, UPI payouts, admin roles

#### Endpoints


##### Partner (`@Access(PARTNER)`, `api/PartnerPapersController.java`)


| Method and path | Body | Answer |
|---|---|---|
| `GET /api/v1/partners/me/papers` | | `{idPhoto: {contentType, size, uploadedAt} or null, references: [{name, mobile}], canChange, maxReferences}` |
| `PUT /api/v1/partners/me/papers/id-photo` | Raw image bytes. `Content-Type` is `image/jpeg` or `image/png` | Papers, as above |
| `PUT /api/v1/partners/me/papers/references` | `{references: [{name, mobile}]}` (0 to 2) | Papers, as above |
| `GET /api/v1/partners/{maidId}/upi` | | `{upiId}` (null if none) |
| `PUT /api/v1/partners/{maidId}/upi` | `{upiId}` | `{upiId}`, cleaned |

- The two UPI endpoints check ownership: a professional reaches only their own `maidId`. Another professional's id gets 403.
- `GET /api/v1/partners/{maidId}/payouts` now has `payTo` (the UPI ID, or null).
- `POST /api/v1/partners/{maidId}/payouts` is refused without a UPI ID. Each payout line's note reads "Sent to `<upi>` (simulated)".

##### Admin (`@Access(ADMIN)`)


| Method and path | Area | Notes |
|---|---|---|
| `GET /api/v1/admin/me` | GENERAL | `{accountId, mobile, name, role, roleLabel, areas: {AREA: "READ" or "CHANGE"}}`. Areas the role can't see are left out. |
| `GET /api/v1/admin/admins` | ADMINS | `{admins: [{accountId, mobile, name, role, roleLabel, since, you}], roles: [{role, label, description}]}` |
| `POST /api/v1/admin/admins` | ADMINS | `{mobile, name, role}` returns 201 with the new member. `role` is case-insensitive. |
| `PUT /api/v1/admin/admins/{accountId}/role` | ADMINS | `{role}` |
| `DELETE /api/v1/admin/admins/{accountId}` | ADMINS | 204. Closes the admin account and signs it out everywhere. |
| `GET /api/v1/admin/partners/{maidId}/papers` | DOCUMENTS | `{idPhoto, references, upiId}` |
| `GET /api/v1/admin/partners/{maidId}/papers/id-photo` | DOCUMENTS | The bytes. Headers: `Cache-Control: no-store`, `X-Content-Type-Options: nosniff`, `Content-Disposition: inline`. Each view is audited. |
| `PUT /api/v1/admin/partners/{maidId}/schedule` | PROFESSIONALS | `{days, from, to, services: {SKILL: price}, openToBoosts, reason}`. Returns the same `PartnerDetailResponse` as `GET /admin/partners/{id}`. |

The schedule endpoint **moved**. It used to be `AdminController.PUT /partners/{maidId}/schedule`, which took no reason and was not used by the portal. Now it lives in `AdminPartnerReviewController`, requires a reason, writes `SCHEDULE_CHANGED {reason}` to the audit log, and sends the live event `profile` (`{id: maidId}`) to `maid:<maidId>`.

#### Error codes


| Status | Code or field | When |
|---|---|---|
| 409 | `UPI_ID_MISSING` | Withdrawal without a UPI ID: "Add your UPI ID before withdrawing: payouts go to it" |
| 409 | `PAPERS_LOCKED` | Papers changed when the status is not APPLIED or REJECTED |
| 409 | `APPLY_FIRST` | Papers sent before any application |
| 404 | `NO_ID_PHOTO` | An admin opens a photo that doesn't exist |
| 409 | `ALREADY_ADMIN` | The number is already an admin |
| 409 | `LAST_OWNER` | Changing the role of, or removing, the last owner |
| 409 | `REMOVE_SELF` | An admin removes themself |
| 403 | `NO_ADMIN_ROLE` | An admin account with no role (no row and not configured) |
| 403 | `ROLE_NOT_ALLOWED` | "Your role (X) can't see this" (reads) or "...can't change this" (writes) |
| 409 | `LAST_ADMIN` (existing) | Deleting your own account now means "the last owner": "Add another owner before deleting the last one" |
| 400 | field errors | `photo` (missing, type, size), `references`, `upiId` ("Enter a UPI ID like name@bank"), `mobile`, `role`, `reason` |

#### Roles and the `@Area` mechanism


- **Single source of truth:** `domain/admin/AdminArea.java`. Each area lists the roles that may read it and the roles that may change it.

  | Area | Read | Change |
  |---|---|---|
  | GENERAL (default) | all | OWNER, OPERATIONS |
  | PROFESSIONALS | all | OWNER, OPERATIONS |
  | DOCUMENTS | OWNER, OPERATIONS | OWNER, OPERATIONS |
  | CUSTOMERS | all | OWNER, OPERATIONS |
  | BOOKINGS | all | OWNER, OPERATIONS |
  | BOOKING_NOTES | all | all |
  | BOOKING_CANCELLATIONS | all | all |
  | MONEY | all | OWNER, FINANCE |
  | RULES | all | OWNER, FINANCE |
  | COUPONS | all | OWNER, FINANCE |
  | CATALOGUE | all | OWNER, OPERATIONS |
  | ADMINS | OWNER | OWNER |

- **Annotation:** `api/Area.java`, written `@Area(AdminArea.X)`, goes on a controller class or a method. A method's annotation wins over its class's.
- **Enforcement:** `AuthInterceptor` checks the area on every `@Access(ADMIN)` handler, using the handler method and never the URL.
  - GET and HEAD need read access. Every other method needs change access.
  - **Default:** an admin endpoint with no `@Area` is GENERAL. Everyone can read it; only OWNER and OPERATIONS can change it.
- **Role lookup:**
  1. The admin's `admin_members` row.
  2. Otherwise, an admin whose mobile is in `auth.admin-mobiles` is OWNER. This is how 9000000099 is OWNER in dev.
  3. Otherwise, 403 `NO_ADMIN_ROLE`.
- **Annotated so far:**
  - `AdminController`:
    - editPartner, partnerStatus, deletePartner: PROFESSIONALS
    - editCustomer, accountStatus, deleteAccount: CUSTOMERS
    - note: BOOKING_NOTES
    - cancel: BOOKING_CANCELLATIONS
    - reassign: BOOKINGS
  - `WalletController`: admin wallet GET and adjust are MONEY.
  - `MaidController.onboard`: PROFESSIONALS.
  - Whole classes: `RulesController` RULES, `AdminCouponController` COUPONS, `AdminCatalogueController` CATALOGUE.
- Also annotated: `AdminSupportController` SUPPORT_CASES (every role reads and settles reports), the admin gift-card
  list MONEY, and the company cancellation BOOKINGS.
- **Portal side:** `admin/Access.kt` maps each `Section` to an area, and `LocalAdminMe` is provided by the workspace after `GET /admin/me`.
  - The side navigation lists only readable sections. A section the role can't read shows "Not part of your role".
  - Change buttons are hidden with `canChange(AdminArea.X)`.
  - Add any new section to `Section.area`. The `when` there is exhaustive, so the compiler will point to it.

#### Demo admins (dev profile, `demo-data.seed=true`)


All sign in with code 123456 in dev.

| Number | Role | Name |
|---|---|---|
| 9000000099 | OWNER | Configured in `auth.admin-mobiles` |
| 9000000081 | OPERATIONS | Demo Operations |
| 9000000082 | FINANCE | Demo Finance |
| 9000000083 | SUPPORT | Demo Support |

They are seeded by `infrastructure/seed/DemoAdminsSeeder.java`.

### Production safeguards: rate limits, several servers, push, release builds

#### What each fix does


##### Rate limiting

- Server port `RateLimiter`. The default is `InMemoryRateLimiter`: token buckets with bounded memory (idle buckets are
  swept, and the whole map is cleared above `max-keys`).
- `RateLimitInterceptor` runs twice:
  - Per client address at order -100, before the sign-in check, so a flood is refused before any token work.
  - Per signed-in account at order 100, after the sign-in check.
- Each request counts against the first rule whose paths match. The last rule, `everything`, is `/api/**`, so new
  endpoints are covered automatically.
- Refusals are 429 with `Retry-After` and the usual problem body. This reuses `RateLimitedException`, so it matches
  the existing code limits.
- `X-Forwarded-For` is believed only from addresses in `rate-limit.trusted-proxies`, read from the right
  (`ClientAddress`).
- Configured in `application.yml` under `rate-limit.*`:

  | Rule | Paths | Per address | Per account |
  |---|---|---|---|
  | `sign-in` | `/api/v1/auth/**` | 30/min | none |
  | `lookups` | search, availability, slots, places, cart quote and slots, quotes, city match, waitlist | 240/min | 120/min |
  | `everything` | `/api/**` | 1200/min | 600/min |

  The per-address limits are generous because Indian mobile carriers put many users behind one address (CGNAT).
- To share counts across servers, declare a `RateLimiter` bean (for example Redis- or Postgres-backed).
  `RateLimitConfig` picks it up instead of the in-memory one.
- `src/test/resources/application.properties` sets `rate-limit.enabled=false`. `RateLimitTest` switches it on with
  tiny limits.

##### More than one server (storage: postgres)

- **Locks.** `PostgresAdvisoryLockManager` replaces `PerMaidLockManager` when `storage.kind=postgres`.
  - It takes the in-process lock first, then `pg_advisory_lock(hash(key))`.
  - Each thread holds one connection for all the locks it has at that moment.
  - Those connections come from a separate small Hikari pool (`ClusterConfig.LockPool`). That pool is deliberately not
    a `DataSource` bean, so Spring's own pool is untouched.
  - Settings: `cluster.lock-connections` (10) and `cluster.lock-wait-seconds` (10).
  - `ApplicationConfig.maidLockManager` now has `@ConditionalOnProperty(storage.kind=memory, matchIfMissing)`.
- **Live updates.**
  - `LiveUpdates` has a `Relay`, `localRelay()` by default. `PostgresLiveRelay` sends `pg_notify('live_updates', …)`
    with ids only, and listens on its own dedicated connection, reconnecting with backoff up to 30 s.
  - Every server, the sender included, delivers what it hears to its own subscribers.
  - `ApplicationConfig.liveUpdates` takes `ObjectProvider<LiveUpdates.Relay>`.
- `TwoServersTest` starts two full app contexts on the test database. It covers: a lock held on one server blocks the
  other; an event or session end published on one reaches subscribers on the other; the device table is shared; a
  session opened on one is accepted on the other until signed out there; and a session survives a restart (a new
  context on the same database), with only its hash in the table.

##### Stream closes on sign-out, suspension and deletion

- `LiveSessionRepository` wraps both session repositories in `StorageConfig`. Every save of a revoked session calls
  `LiveUpdates.endSession(id)`, which is relayed to every server.
- `EventsController` subscribes with `subscribe(sessionId, audiences, subscriber, emitter::complete)`.
- Sign-out, `revokeAll` (suspension) and deletion all save revoked sessions, so they all go through this path.
  `PushAndSignOutApiTest` tests sign-out.

##### Push notifications

- **Endpoints.** `POST /api/v1/me/devices` takes `{token, platform: ANDROID|IOS}`; `DELETE /api/v1/me/devices` takes
  `{token}`. Both need sign-in and answer 204.
  - The token goes in the body, never the URL, because it is a credential.
  - DELETE only removes the caller's own token, and answers the same whether or not the token was theirs.
- **Ownership.** A device belongs to the session that registered it last. Pushes go only while that session is open.
  A device whose session ended, or that the push service reports as gone, is deleted.
- **What is pushed.** `PushNotifier` is a `LiveUpdates.Sink`, so it pushes exactly what the live stream carries:
  - `account:X` goes to X's devices.
  - `maid:M` goes to the devices of M's own account.
  - It runs once, on the publishing server, on a background thread.
  - The payload is ids only: `type` and `id`. On Android that is an FCM data message at high priority; on iOS an APNs
    background push (`content-available`).
- **Senders.** `PlatformPushSender` routes by platform to `FcmPushSender` (HTTP v1, service-account JWT RS256 →
  OAuth token, cached), `ApnsPushSender` (HTTP/2, ES256 JWT renewed every 50 min), or `SimulatedPushSender`. The
  simulated one logs `Push (simulated) to ANDROID …abc123 for account …: booking <id>` and keeps the last 200.
- **App side (core).** `PushTokenSource` (interface), `SimulatedPushTokens` (a stable `sim-<32 hex>` per install) and
  `ServerPushRegistration`.
  - Registration happens on every sign-in and every token change, retrying with backoff.
  - The apps don't need to call anything on sign-out: the server stops pushing when the session ends.
  - Wired in `AppGraph` and `PartnerGraph` through a new optional `pushTokens` parameter (null in tests), and in all
    four platform entry points with the simulated source.
- **Table.** `devices` (V12).

###### Credentials needed for real pushes (nothing else changes)


| Platform | Server settings (environment variable) | Where it comes from | App side |
|---|---|---|---|
| Android (FCM) | `push.fcm.project-id` (`FCM_PROJECT_ID`) | Firebase console → Project settings → General → Project ID | Add `google-services.json`, Firebase Messaging and a `PushTokenSource` that returns `FirebaseMessaging.getInstance().token` and the tokens from `onNewToken`; ask for POST_NOTIFICATIONS on Android 13+ |
| | `push.fcm.service-account-file` (`FCM_SERVICE_ACCOUNT_FILE`) | Firebase console → Project settings → Service accounts → Generate new private key; a JSON file you keep outside the repo | |
| iOS (APNs) | `push.apns.team-id` (`APNS_TEAM_ID`) | Apple Developer → Membership → Team ID | Turn on the Push Notifications and Background Modes (remote notifications) capabilities, then add a `PushTokenSource` that hands over the token from `didRegisterForRemoteNotificationsWithDeviceToken` |
| | `push.apns.key-id` (`APNS_KEY_ID`) and `push.apns.key-file` (`APNS_KEY_FILE`) | Apple Developer → Keys → a key with Apple Push Notifications service: the Key ID and the `AuthKey_<KeyID>.p8` file (it can be downloaded only once) | |
| | `push.apns.bundle-id` (`APNS_BUNDLE_ID`) | `com.maidondemand.app.MaidOnDemand` | |
| | `push.apns.sandbox` (`APNS_SANDBOX`) | `true` for Xcode builds, `false` for TestFlight and the App Store | |

If any of a platform's settings is set but incomplete or unreadable, the server refuses to start. The start-up log
names which sender each platform uses.

##### Release builds

- **Android** (both apps):
  - `buildConfig = true` and `BuildConfig.SERVER_URL`. It is empty in debug, where the app uses the emulator's
    10.0.2.2 or localhost via adb reverse, as before.
  - Release reads Gradle property `-Pmaidondemand.serverUrl=https://…` or environment variable
    `MAIDONDEMAND_SERVER_URL`.
  - `checkReleaseServerUrl` runs before `preReleaseBuild` and `generateReleaseBuildConfig`. It stops the build unless
    the address is an `https://` URL.
  - Verified: no property fails, `http://` fails, `https://api.example.com` builds and the URL lands in BuildConfig.
- **iOS:**
  - `Config.xcconfig` sets `SERVER_URL = http:/$()/localhost:8080` and `SERVER_URL[config=Release] =` (empty).
  - `Info.plist` gains `ServerURL = $(SERVER_URL)`.
  - `core/iosMain …/config/BuiltInServer.kt` reads it. A release build without an `https://` address stops at launch
    with a message naming the setting.
  - Xcode has no build-time check without a script phase. Adding one means editing `project.pbxproj` by hand, which
    I avoided.
- The rule is one pure function, `core …/config/ServerAddress.choose`, used by both Android apps and iOS, and tested in
  `ServerAddressTest`.
- To ship: `./gradlew :androidApp:assembleRelease -Pmaidondemand.serverUrl=https://api.example.com`. For iOS, set
  `SERVER_URL[config=Release] = https:/$()/api.example.com`.

##### Coupon and Pass races

- `CustomerLocks.checkout(customerId)` is one lock key per customer, taken through `MaidLockManager`, so it is an
  advisory lock across servers on Postgres.
- `BookingService.bookCart(customerId, …)`, a new overload, runs the plan (the coupon and Pass checks) and the save
  under that lock. `CartService.book` calls it.
- `PromoService.buyPass` checks and buys under the same lock. Its constructor gains a `MaidLockManager`.
- Lock order is always checkout → maid → wallet.
- `CheckoutRaceTest` releases 8 simultaneous checkouts at once, repeated 5 times each, for both the coupon and the
  Pass. I checked it really catches the race: with the lock temporarily disabled, all 10 runs fail; with it, all pass.

##### Idempotency fingerprints

- `Fingerprint.of(parts…)` writes:
  - BigDecimals by value: `54.6` and `54.60` are equal, as are `0.00` and `0`.
  - Maps sorted by key.
  - Records field by field, through reflection.
- Every fingerprint now uses it: `BookingService.book`, `CartService.book`, `CancellationService`,
  `PaymentService.fingerprint`, `PromoService.buyPass` and `WalletService.topUp`.
- Keys already stored with the old text form won't match a retry made right across the upgrade. That only matters for
  a request retried during a deploy.

### Devices and device integrity

Every request from the apps says which app and phone sent it. The server logs it with every line the request writes,
keeps it with the signed-in session so the admin portal can list an account's devices, and can ask the phone to prove
it is genuine on sensitive calls (off until Play Integrity and App Attest are set up).

#### The headers

Sent by every HTTP client in the apps (`DeviceHeaders` in the app's `core/device`) and the admin portal. All optional:
an old app, a web page or curl sends none and works as before.

| Header | Example | |
|---|---|---|
| `X-Client-App` | `customer`, `partner`, `admin` | which app |
| `X-Client-Version` | `1.0` | the version people read |
| `X-Client-Build` | `3` | the store's build number (versionCode, CFBundleVersion) |
| `X-Client-Platform` | `android`, `ios`, `web` | |
| `X-Client-OS` | `15`, `18.2` | the operating system's version |
| `X-Client-Device` | `samsung SM-S911B`, `Apple iPhone15,3` | maker and model |
| `X-Client-Locale` | `en-IN` | the phone's language and region |
| `X-Client-TimeZone` | `Asia/Kolkata` | the phone's time zone (support only; times are always IST) |
| `X-Install-Id` | a UUID | random, made by the app on its first launch; not a hardware id |
| `X-Device-Attestation` | a platform token | sensitive calls only, when the platform gives one; never logged or stored |

`ClientInfoFilter` (just after `StrictPathFilter`) reads them into a `ClientInfo` (`domain/account`), cleaned so a
header can't forge a log line or put markup in the portal: only letters, digits, spaces and `. _ - + : / ( ) ,` are
kept, each value is cut to 64 characters, the build must be a plain number and the install id a UUID, or the field is
dropped. A request without an app and an install id is `ClientInfo.UNKNOWN`. Controllers get it as
`@RequestAttribute(ClientInfoFilter.CLIENT) ClientInfo client` and pass it to services; it is a claim, never a reason
to allow anything.

#### Logging

While a request runs, the filter puts `app`, `appVersion` (`1.0+3`), `platform` (`android 15`), `device` and
`installId` in the logging MDC and removes them after. `logging.pattern.level` in application.yml prints them on every
line:

```
INFO [partner 1.2+7 android 15 samsung SM-S911B 1f0e5d4c-...] ... Device check partner-arrived (record): MISSING
INFO [- - - - -] ...   (start-up, schedulers, or a request that said nothing)
```

Tokens, codes and attestation tokens are never put in the MDC or logged.

#### Devices per session

- The session records the `ClientInfo` it signed in with (`AuthService.verify`), and the latest one each time its last
  use is written, at most every 5 minutes (`AuthService.SEEN_EVERY`). A request that says nothing leaves it alone.
- Stored as columns of the session (V15: `client_app`, `client_version`, `client_build`, `client_platform`,
  `client_os`, `client_device`, `client_locale`, `client_time_zone`, `install_id`; indexed by `install_id`), not a
  table of their own: a session is one signed-in device, the two are one-to-one and read together, and the session
  sweep (`SessionSweeper`) deletes the device details with the session, so there is no second retention rule. In
  memory, the same on `Session.client`.
- The portal reads them per account (`SignedInDevices`, `AdminDevicesController`). A device's `id` is the first 16
  characters of the session's hash: enough to sign it out, never enough to use the session.

#### Device integrity

`integrity.actions` in application.yml sets each sensitive action to `"off"`, `"record"` or `"block"` (quote them:
YAML reads a bare `off` as false; an unknown action or mode stops the start). Every action is `off` by default,
`dev` included.

| Action | Where |
|---|---|
| `partner-sign-in` | `POST /auth/verify` with a professional's code (`AuthService.verify`, before the code is used up) |
| `partner-arrived` | `POST /bookings/{id}/occurrences/{o}/arrived` |
| `partner-start` | `POST /bookings/{id}/occurrences/{o}/start` |
| `wallet-top-up` | `POST /wallet/top-ups` |
| `gift-card-buy` | `POST /gift-cards` |
| `referral` | `POST /wallet/referral` |

- Handlers are marked `@Integrity(IntegrityAction.…)`; `IntegrityInterceptor` runs after `AuthInterceptor` and hands
  each call to `IntegrityGuard` with the `X-Device-Attestation` header. Sign-in calls the guard itself, as its
  action depends on the role in the code.
- `off`: nothing. `record`: the token goes to the `AttestationVerifier` port (no token is `MISSING`), and the verdict
  is logged and audited as `DEVICE_CHECKED` (`{action, mode, outcome, reason, refused}`, target the install id); the
  request goes ahead. `block`: the same, and anything but `PASSED` is refused with 403 problem+json
  `DEVICE_CHECK_FAILED` before the handler runs.
- Today the verifier is `NotConfiguredAttestationVerifier` (every verdict `NOT_CONFIGURED`), and the server refuses to
  start with any action in `block` until a real verifier bean exists, as it would refuse every request.

**Switching on Play Integrity and App Attest** (needs the apps published and signed through Play and the App Store):

1. Android: link the Play Console app to a Google Cloud project and turn on the Play Integrity API. In the app,
   implement `PlayIntegrityAttestation` (core `androidMain`) with `com.google.android.play:integrity`'s standard
   request, hashing the action and the request's idempotency key or body into `requestHash` (see `DeviceAttestation`).
2. iOS: add the App Attest capability; implement `AppAttestAttestation` (core `iosMain`) with `DCAppAttestService`:
   one attested key per install (registered with the server once), then an assertion per call over the same hash.
3. Server: add one `AttestationVerifier` bean that routes by `ClientInfo.platform()`: Android tokens to Google's
   `decodeIntegrityToken` (service account in a file, like the FCM one) checking package name, certificate digest,
   `MEETS_DEVICE_INTEGRITY`, `PLAY_RECOGNIZED` and the request hash; iOS assertions against the stored key, checking
   the app id, counter and hash. `IntegrityConfig` picks the bean up instead of the not-configured one.
4. Set the actions to `"record"` first, read the `DEVICE_CHECKED` audit lines for a week (old builds have no token),
   raise `app-versions.*.minimum-build` past the last build without attestation, then move actions to `"block"`.

**Other signals, such as a mock location.** `IntegrityGuard.judge(action, actor, client, verdict)` applies the same
modes to a verdict reached any other way. The visit flow's fake-GPS check can use it: add an action (say
`VISIT_LOCATION("visit-location")`) to `IntegrityAction`, set it in `integrity.actions`, and where "on my way" or
"I've arrived" sees a location the platform marked as mock, call
`judge(VISIT_LOCATION, me, client, IntegrityVerdict.fail("mock location"))` (or `IntegrityVerdict.pass()`). It is then
off, recorded or blocked by configuration, audited like every other check, and refused with the same
`DEVICE_CHECK_FAILED`.

#### Privacy

What is collected, why, how long it is kept and what the store listings must say is in the app's
[docs/DEVICE_DATA.md](https://github.com/Ar-j-u-n/maid-on-demand/blob/main/docs/DEVICE_DATA.md). In short: no hardware identifiers; the device details
live only as long as the session (the session sweep deletes them); log lines carry the app, version, platform, model
and install id for as long as the logs are kept, so set the log retention (30 days is plenty).

### Visit photos and a genuine arrival

A professional takes **before** photos once they have arrived, then enters the start code; after the work they take
**after** photos, then finish. The server refuses a start without the before photos and a finish without the after
photos, so the app can't skip them. Code: `application/VisitPhotoService.java` (rules, views, retention),
`application/LocationIntegrity.java` (simulated and far-away readings), `api/VisitPhotoController.java`.

#### Endpoints (all under `/api/v1`)

| Who | Method and path | Body | Answer |
|---|---|---|---|
| the visit's professional | `POST /bookings/{id}/occurrences/{occ}/photos?kind=BEFORE\|AFTER&lat=&lng=&accuracyMeters=&mocked=` | the picture's bytes, `Content-Type: image/jpeg` or `image/png`; the usual device headers | 201 `Photos` (their own, after it) |
| the visit's professional | `DELETE /bookings/{id}/occurrences/{occ}/photos/{photoId}` | | 200 `Photos` (after it) |
| booking's customer, its professional, admin | `GET /bookings/{id}/occurrences/{occ}/photos` | | `Photos` |
| anyone holding a link | `GET /visit-photos/{photoId}?expires=&signature=` | | the JPEG (`Cache-Control: private`) |
`Photos = {before:[Photo], after:[Photo], minBefore, minAfter, maxPerKind}`, also on every occurrence of a
`BookingResponse` (`occurrences[].photos`) and on each partner job (`photos`).
`Photo = {id, kind, url, takenAt, width, height, stamp}`. `url` is relative (`/api/v1/visit-photos/…`): the apps
put their server address in front. `stamp = {takenAt, lat, lng, accuracyMeters, mocked, distanceMeters, far, device}`
is filled for admins only (null for the customer and the professional). A professional sees only their own photos of
the visit.

On-the-way and arrived now take the reading as an optional body, `{lat, lng, accuracyMeters?, mocked?}`, and the
location endpoint takes `mocked?` too. `mocked` is what the phone says about the reading (Android `Location.isMock`,
iOS `isSimulatedBySoftware`); it is a hint, not proof.

#### Rules

- **When:** before photos from "I've arrived" until the start code is entered (the visit is `SCHEDULED` and the
  professional's latest step is `ARRIVED`); after photos while the visit is `IN_PROGRESS`. A photo can be deleted
  (a retake) only in its own phase. Outside it: 409 `PHOTO_NOT_NOW`.
- **How many:** at most `max-per-kind` of each kind (409 `PHOTO_LIMIT`). Start needs `min-before` before photos
  (409 `BEFORE_PHOTOS_NEEDED`), finish needs `min-after` after photos (409 `AFTER_PHOTOS_NEEDED`); both checks are
  in `PartnerJobService`, behind the `VisitPhotoGate` port.
- **What:** JPEG or PNG by its first bytes (not by the header), at most `max-size`; anything else is 400
  `errors.photo`. Pictures over 50 megapixels are refused before they are decoded.
- **Re-encoded:** every photo is decoded and written again as a JPEG no larger than `max-side`, so EXIF (GPS, phone
  serials, owner names) and any other metadata are dropped. The server ignores EXIF orientation, so the apps rotate
  the picture upright before sending it.
- **Watermark:** a translucent band across the bottom, scaled to the picture, with three lines in fixed English
  (`PhotoStampText`; Indian date format, server clock, India time):
  1. `Before photo 11/01/2027 9:42 AM IST`
  2. `12.97190, 77.64120 ±12 m near Indiranagar, Bengaluru`, plus `(simulated location)` and/or
     `(4.5 km from the address)`; `Location not shared` without a reading. The area is the last parts of the
     booking address, without the pincode.
  3. `{device} for {professional's name} ({id}), booking #{reference}`
  The same facts are kept as columns beside the photo and shown to admins. The server needs fonts installed
  (fontconfig plus any TrueType font) to draw the text; the JDK's default container images have them.
- **Device name:** the request's `ClientInfo` device (the `X-Client-Device` header every app request carries, see
  *Devices and device integrity*), made fit for the picture in one place, `application/PhotoDevice.java`: at most
  60 characters, letters, digits, spaces and `._()-,+` only; `Unknown device` when the request didn't say.
- **Retention:** `VisitPhotoSweeper` deletes photos taken more than `keep-days` ago (every `sweep-minutes`; 0 = off).
  A photo is a picture of someone's home, so it goes when it is no longer useful for a dispute.

#### Privacy

Photos of a customer's home are visible only to that customer, the visit's professional (their own photos only) and
admins. Anyone else gets 404, as if the visit had no photos. The picture itself is served only through a link signed
with HMAC-SHA256 (a key derived from `auth.token-secret`), valid for `link-minutes` to two windows of it; links are
snapped to that window so a picture can be cached. A changed id, expiry or signature, or an expired link, is 404.
Pictures are never in a booking response or the audit log; the log records `VISIT_PHOTO_ADDED` and
`VISIT_PHOTO_REMOVED` with the photo's id and kind.

#### A genuine arrival (`LocationIntegrity`)

- A reading the phone marks as simulated is handled per action by `visit-integrity.mocked-location.{on-the-way,
  arrived, location}`: `off` (ignored), `record` (accepted, audit `MOCK_LOCATION`), `block` (409 `MOCK_LOCATION`).
- "I've arrived" with a reading farther than `arrive-within-meters` (plus the reading's accuracy, capped at the same
  distance) from the booking's map point is handled by `far-arrival`: `record` (audit `ARRIVED_FAR`) or `block`
  (409 `TOO_FAR_TO_ARRIVE`, "You're about 4.5 km from the address…"). Without a reading, when the booking has a map
  point: `record` (audit `ARRIVED_UNLOCATED`) or `block` (409 `LOCATION_NEEDED`). Bookings without a map point are
  not checked.
- Defaults: on-the-way `record`, arrived `block`, location `record`, far-arrival `block`, 500 m. The dev profile
  sets them all to `off`, so the simulator and the contract tests aren't refused.
- The device-integrity policy (V15, off/record/block per action) is the natural home for these modes: the three
  actions map onto its actions one to one, and `LocationIntegrity.check` stays the one place that decides.

#### Config (application.yml)

`visit-photos.*` (`VisitPhotosProperties` → `VisitPhotoRules`): `max-size` 2MB, `max-per-kind` 4, `min-before` 1,
`min-after` 1, `max-side` 2560, `link-minutes` 10, `keep-days` 90, `sweep-minutes` 60. The tests' properties set the
minimums to 0 (photos are tested in `VisitPhotoApiTest`) and the sweep off.
`visit-integrity.*` (`VisitIntegrityProperties` → `LocationIntegrity.Rules`): `mocked-location.on-the-way`,
`mocked-location.arrived`, `mocked-location.location`, `far-arrival`, `arrive-within-meters`. Quote `"off"` in YAML.

#### Storage

`VisitPhotoStore` port: in memory by default; PostgreSQL table `visit_photos` (V16) with the picture as `bytea` and
the stamp facts as columns, so every server sees every photo (`TwoServersTest`). Lists never read the picture column.

#### Error codes (409 unless stated)

`PHOTO_NOT_NOW`, `PHOTO_LIMIT`, `BEFORE_PHOTOS_NEEDED`, `AFTER_PHOTOS_NEEDED`, `MOCK_LOCATION`, `TOO_FAR_TO_ARRIVE`,
`LOCATION_NEEDED`, plus `NOT_ACCEPTED` / `ALREADY_CANCELLED`; 400 `errors.photo` (empty, too big, not JPEG/PNG, or
unreadable) and `errors.kind`; 404 for a photo or link that isn't yours or isn't valid.

## Design

```
api/             controllers, DTOs, ApiExceptionHandler (the only place that knows HTTP status codes),
                 AuthInterceptor (who may call which route) and Ownership (whose booking it is)
application/     use cases (BookingService, PaymentService, CancellationService, MaidSearchService,
                 PartnerService, PartnerJobService, EarningsService, AuthService, AccountService, ...)
  port/          MaidRepository, BookingRepository, PaymentRepository, IdempotencyStore, PaymentGateway, MaidLockManager,
                 AccountRepository, OtpRepository, SessionRepository, AuditLog, OtpSender, TokenCodec,
                 RuleSetRepository (RuleBook keeps the versions; QuoteService prices a visit),
                 LedgerRepository, ReferralRepository (WalletLedger moves money; WalletService tops up, refers,
                 adjusts; BalanceAwareGateway sends BALANCE payments to the ledger),
                 AddressRepository, WaitlistRepository (AddressService, CityService)
domain/          plain Java: no Spring, no Jakarta, no Jackson (enforced by ArchitectureTest)
  maid/          Maid, AvailabilityWindow (Weekly | OneOff), TimeSlot, Skill, Pricing
  discovery/     MaidSearchCriteria, MaidFilterStrategy + one class per filter
  booking/       Booking, BookingOccurrence, statuses, BookingStrategy (Instant, Scheduled, Recurring),
                 PartnerDecision and VisitStatus (the partner app's side of a booking)
  payment/       PaymentRecord, PaymentMethodStrategy (Card, Upi, Wallet, Balance), RefundDestination, IdempotencyKey
  cancellation/  CancellationPolicy (FullRefund; the tiered one is the rule set's), CancellationScope, RefundResult
  rules/         RuleSet: PricingRules (Surcharge, PriceBreakdown), SlotRules, CancellationRules (RefundTier,
                 RefundStep), PartnerRules, WalletRules
  wallet/        Wallet (the balance from its entries), LedgerEntry, Bucket, EntryType, Referral
  partner/       Commission, WorkSchedule (the partner app's hours, services and prices)
  account/       Account, Role, OtpChallenge, Session, AuditEntry
  location/      Cities (the 30-city catalogue and how a place is matched to one), City, Address, WaitlistEntry
  photo/         VisitPhoto, PhotoKind, PhotoStamp (the watermark's facts), LocationReading
infrastructure/  in-memory and JDBC repositories (persistence/, persistence/jdbc/), HmacTokenCodec, LoggingOtpSender,
                 AdminSeeder, MockPaymentGateway, PerMaidLockManager, Spring @Configuration, OpenAPI info
resources/db/    Flyway migrations for the postgres profile
resources/static customer app (index.html, app.css, app.js) and ops console (ops.html, ops.css, ops.js)
```

The application layer is also free of Spring. Beans are built in `infrastructure/config`, which is the only place
that picks an adapter.

Two use cases are a front door with collaborators behind it, each with one job, all package-private:

- `CartService` (the cart API's shapes and entry points): `CartReader` (the app's lines into a priced `Cart`, and who
  could take it), `CartBilling` (one visit's bill), `CartPromos` (coupons and the Pass), `CartTimes` (Instant, the
  times on offer, and the one `reach` rule for who is free), `CartRepeats` (weekly repeats), `CartQuotes` (the
  checkout's bill) and `CartCheckout` (booking it). The grid of days and parts of the day is `ChangeTimes`, shared
  with moving a visit.
- `SupportService` (reports, the support team's list, refund lines): `SupportEligibility` (what can be reported and
  when) and `SupportSettlement` (moving the money for a decision and closing the report).

**Key decisions**

- **Time** is a half-open `TimeSlot [start, end)`, so back-to-back bookings don't clash. Overlap is
  `a.start < b.end && b.start < a.end`. Times are stored as `Instant`. Working hours are local times read in the
  maid's `ZoneId`. Recurrences step in local time, so a 10:00 visit stays at 10:00 across DST.
- **Availability is never stored.** "Free" means the slot falls inside a working window and overlaps none of the
  maid's non-cancelled occurrences, worked out on every query. Cancelling an occurrence makes its slot free at once.
- **Bookings own occurrences.** A recurring booking is materialized into concrete `BookingOccurrence`s up to a
  90-day horizon (`booking.recurring.horizon-days`). Each occurrence carries its own price and status. The booking
  status is derived from them, never stored, so the two can't drift apart.
- **State machines are explicit.** Occurrence: `PENDING_PAYMENT → CONFIRMED → CANCELLED` (or
  `PENDING_PAYMENT → CANCELLED`); `CANCELLED` is final. Visit: `SCHEDULED → IN_PROGRESS → COMPLETED`, and a started
  visit can't be cancelled. Partner decision (per booking): `PENDING → ACCEPTED | DECLINED`, both final. Payment:
  `SUCCEEDED → REFUNDED` once; `FAILED` is final.
  Illegal moves throw `InvalidStateTransitionException` (409).
- **Strategies keep extensions local.** A new booking type, payment method, search filter or refund policy is one
  new class plus one bean. `MaidSearchService` receives every `MaidFilterStrategy` bean and never changes.
- **Domain objects are immutable.** Every change returns a new object, and the repository replaces the old one with
  a single atomic put, so readers never see a half-updated booking.

**Concurrency**

- Booking: `PerMaidLockManager` holds one `ReentrantLock` per maid, kept in a `ConcurrentHashMap`. Reading the busy
  slots and saving the new booking happen under that lock, so two requests can't both take the same slot. Different
  maids don't block each other. A test fires 24 overlapping requests at once and checks that exactly one wins.
- Payment: the Idempotency-Key is claimed atomically (`putIfAbsent`) together with a fingerprint of the request.
  - Same key and same request: the first result comes back and nothing is charged again.
  - Same key with a different request, or while the first request is still running: 409.
  - A key whose request failed validation is released, so the client can retry with it.
  - A declined charge stays bound to its key; retry with a new key.
- The gateway call runs **outside** the maid lock, so a slow gateway never blocks bookings. Only the
  `PENDING_PAYMENT → CONFIRMED` step takes the lock. If the visit was cancelled while the charge was in flight,
  the charge is refunded in full and the client gets a 409. Every refund of a payment uses the same gateway key
  (`refund-<paymentId>`), so a payment can't be refunded twice even if two paths race.

**Assumptions**

- Money is INR in `BigDecimal` with 2 decimals. Price = the service rate for the duration, pro rata, plus any
  surcharge and tip (see *Prices and rules*).
- Refunds follow the notice given before the visit, under the booking's own rule set (version 1: 24 h or more → 100%,
  2 h or more → 50%, less → 0; the tip always comes back). `application.yml` only seeds version 1; after that,
  rules change by publishing a version.
- A cancellation can include a visit that is under way. Visits that have already ended are never touched:
  `ENTIRE_SERIES` cancels only visits that haven't ended, paid or not, and leaves past ones as they are.
- A recurring booking is all-or-nothing: if any visit clashes, nothing is booked and the 409 lists the clashing
  slots. An open-ended recurrence stops at the horizon. An explicit `count` or `until` that would go past the
  horizon is rejected, rather than silently giving fewer visits.
- A weekly working window stays within one day (no overnight shifts).
- Search ranks by rating (highest first), then hourly rate (lowest first), and quotes the price of the requested
  window. A city-wide search puts professionals from the area asked for first.
- Cards are accepted only as gateway tokens (`tok_…`); raw card numbers are rejected.
- Idempotency keys are global, not per customer.

## PostgreSQL

The `postgres` profile swaps the in-memory adapters for JDBC ones behind the same ports (`StorageConfig`). Each
aggregate is a JSONB document (`StorageJson`), with the columns queries need beside it: `maids`, `bookings` (with
`maid_id`, `customer_id` and the first start and last end, so busy-slot lookups read only the bookings that overlap the
range), `payments`, `idempotency_keys` (`INSERT … ON CONFLICT DO NOTHING`), `accounts`, `otp_challenges`, `sessions`
(plain columns keyed by the token's hash, no JSONB), `audit_log`, `rule_sets` (one row per version; a second publish racing for the same version number gets 409
`RULES_CHANGED`), `ledger_entries` (unique per account and reference), `referral_codes`, `referrals`, `addresses`
(by account), `waitlist` (by city) and `visit_photos` (V16, the picture as `bytea`). Everything survives a restart.

Still to do before running more than one instance:

- **Double booking:** the in-JVM lock still guards slots, which only works in a single instance. With a database:
  - *PostgreSQL:* add an exclusion constraint,
    `EXCLUDE USING gist (maid_id WITH =, tstzrange(start_at, end_at, '[)') WITH &&) WHERE (status <> 'CANCELLED')`.
    The database then refuses overlapping rows from any number of instances. Map the violation to 409.
  - *Other databases:* run `SELECT … FROM maid WHERE id = ? FOR UPDATE` inside the booking transaction. This turns
    the per-maid lock into a row lock, and `MaidLockManager` becomes a transaction boundary.
- **Idempotency and codes:** add clean-up jobs for old idempotency keys and sign-in codes.
- **Payment and confirmation:** save the payment and confirm the occurrence in one transaction. To make gateway
  calls survive crashes, use an outbox table plus a reconciliation job, instead of the in-process automatic refund.
- **Queries:** discovery still filters professionals in memory; it can become SQL for the attribute filters plus a
  `NOT EXISTS` overlap check, and a search index (e.g. OpenSearch) can take over at scale.
- **Recurring bookings:** a scheduled job keeps a rolling horizon by materializing the next occurrences.
