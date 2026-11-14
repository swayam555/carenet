# Carenet

Carenet is a patient management platform for clinics, built as Spring Boot microservices. Staff register patients and keep their records up to date. Each patient automatically gets a billing account, and charges and payments are tracked on a running ledger. Two independent services react to every change: analytics keeps clinic statistics, and notifications emails the patient.

It comes with a web console served by the gateway. The console covers:

- patients;
- billing;
- a dashboard;
- notifications;
- system backlog;
- user management.

```
                         ┌─────────────────────────── private network ───────────────────────────┐
 browser / API client    │                                                                       │
 ──────────────────────► │  gateway :4004 ──► auth-service :4005 ─────────────► postgres (auth)   │
   (the only public      │   │  checks every /api call with auth-service (GET /auth/validate)    │
    port)                │   │                                                                   │
                         │   ├─► patient-service :4000 ──gRPC──► billing-service :9001            │
                         │   │        │   (open/close accounts,   └──► postgres (billing)         │
                         │   │        │    charges, payments)                                     │
                         │   │        ├──► postgres (patients + outbox)                           │
                         │   │        └──► Kafka topic "patient-events" (protobuf)                │
                         │   │                  ├──► analytics-service :4002    (group analytics)  │
                         │   │                  └──► notification-service :4003 (group notifications)
                         │   ├─► analytics-service      (GET /api/analytics/summary)              │
                         │   └─► notification-service   (GET /api/notifications)                  │
                         └───────────────────────────────────────────────────────────────────────┘
```

## Services

| Service | Port | What it does |
|---|---|---|
| **gateway** | 4004 (public) | The only way in. It routes `/auth/**` and `/api/**`. Before any `/api` call reaches a service it checks the bearer token with auth-service, then passes the caller on as `X-User-Id` / `X-User-Email` / `X-User-Role`. Clients can't spoof these: the gateway removes them, the `Authorization` header never goes past it, and `X-Forwarded-For` is replaced with the real address. It also rate-limits each client address, adds security headers and serves the web console. |
| **auth-service** | 4005 | Users, BCrypt passwords, HS256 JWTs, and `GET /auth/validate` for the gateway. It has three roles: `ADMIN`, `STAFF` and `VIEWER`. Failed logins are limited per client and email. Changing a user's password, role or active status revokes their existing tokens immediately (tokens carry a version). An admin can't demote themselves or remove the last admin. Optional open sign-up creates view-only accounts. |
| **patient-service** | 4000 | Patient records. It supports search, paging and sorting, validation, unique emails ignoring case, and versioned edits (409 on a stale save). When a patient is created, renamed or deleted, it writes a **billing task** and a **patient event** in the same database transaction as the change. Billing tasks run over gRPC right away and are retried with backoff (5 s up to 5 min) while billing is down. Events sit in an **outbox** and go to Kafka in order, as soon as Kafka is reachable. It also fronts the billing ledger for the console. |
| **billing-service** | 9001 gRPC (4001 health) | Has no REST API. It provides `CreateBillingAccount` (idempotent per patient), `GetBillingAccount`, `AddCharge`, `RecordPayment` and `CloseBillingAccount`. Money is stored in paise (no floating point). Every balance change is a ledger entry with the balance after it. Accounts are locked per patient, so concurrent charges are all counted. Idempotency keys stop double charges, and closed accounts keep their history. It also runs the standard gRPC health service and reflection, so `grpcurl` works. |
| **analytics-service** | 4002 | A Kafka consumer in group `analytics`. It reports current patients, registrations and removals per day (in the clinic's timezone), age groups, gender split, the staff who register most, and recent activity. It stores **no names or emails**. Redelivered events are ignored by event id, late updates never overwrite newer ones, and unreadable messages are recorded and skipped. |
| **notification-service** | 4003 | A Kafka consumer in group `notifications`, so it gets every event independently of analytics. It sends three kinds of email: a welcome, a "details changed" notice, and "record closed". It sends at most one email per event. Failed sends are retried up to 5 times, and staff can resend from the console. Without SMTP settings, messages are recorded ("logged") but not sent. |

Each service has its own database and login on one PostgreSQL server (`infra/postgres-init.sh`), so a service can only reach its own data. Flyway manages every schema.

## Run it

You need Docker. The stack has 9 containers and needs about 2 GB of memory.

```bash
cp .env.example .env          # optional, every value has a local default
docker compose up -d --build --wait
open http://localhost:4004
```

On first start, auth-service creates these sign-ins:

| Email | Password | Role |
|---|---|---|
| `admin@carenet.local` | `carenet-admin` (or `CARENET_ADMIN_PASSWORD`) | ADMIN |
| `staff@carenet.local` | `carenet-demo` | STAFF (only with `CARENET_DEMO_USERS=true`, the compose default) |
| `viewer@carenet.local` | `carenet-demo` | VIEWER |

Without `CARENET_ADMIN_PASSWORD`, a random admin password is generated and printed once in auth-service's log.

**Without Docker**, each service runs on its own with `./mvnw -pl services/<name> -am spring-boot:run`. They use an in-memory H2 database by default, so no setup is needed. patient-service, analytics and notifications still need Kafka on `localhost:9092`. Set `CARENET_DB_URL`, `CARENET_DB_USER` and `CARENET_DB_PASSWORD` to use PostgreSQL.

## Using the API

Everything goes through the gateway on `http://localhost:4004`. The [`api-requests/`](api-requests) folder has ready-made `.http` files, and [`grpc-requests/`](grpc-requests) has `grpcurl` calls for billing.

```bash
TOKEN=$(curl -s localhost:4004/auth/login -H 'Content-Type: application/json' \
  -d '{"email":"staff@carenet.local","password":"carenet-demo"}' | jq -r .token)

curl -s localhost:4004/api/patients -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -d '{
  "name": "Ananya Rao", "email": "ananya@example.com", "phone": "+91 98200 11223", "gender": "FEMALE",
  "dateOfBirth": "1988-02-29", "address": "4 Lake View, Bengaluru", "registeredDate": "2026-11-10"}'
# → 201, with "billing": {"status": "ACTIVE", "accountNumber": "CN-001001"}
```

| Method | Path | Who |
|---|---|---|
| POST | `/auth/login`, `/auth/register` | anyone (register only when `CARENET_OPEN_SIGNUP=true`; creates a VIEWER) |
| GET | `/auth/me` · PUT `/auth/password` | signed in |
| GET / POST · PATCH | `/auth/users` · `/auth/users/{id}` (`name`, `role`, `active`, `password`) | ADMIN |
| GET | `/api/patients?q=&page=&size=&sort=name\|registeredDate\|createdAt\|dateOfBirth&dir=` | any role |
| POST | `/api/patients` | STAFF, ADMIN |
| GET / PUT | `/api/patients/{id}` (PUT may send `version` to detect conflicting edits) | any / STAFF, ADMIN |
| DELETE | `/api/patients/{id}` | ADMIN |
| GET | `/api/patients/{id}/billing` | any role |
| POST | `/api/patients/{id}/billing/charges` `{description, amount, idempotencyKey?}` | STAFF, ADMIN |
| POST | `/api/patients/{id}/billing/payments` `{amount, method: CASH\|CARD\|UPI\|INSURANCE\|BANK_TRANSFER, reference?, idempotencyKey?}` | STAFF, ADMIN |
| GET · POST | `/api/patients/system/backlog` · `/api/patients/system/retry` | any · STAFF, ADMIN |
| GET | `/api/analytics/summary?days=30` | any role |
| GET | `/api/notifications?status=&q=&page=` · `/api/notifications/stats` | any role |
| POST | `/api/notifications/{id}/resend` | STAFF, ADMIN |

OpenAPI descriptions are at `/auth/v3/api-docs` and `/patients/v3/api-docs`.

Every error has the same shape, `{status, error, message, fields?, path, timestamp}`:

| Status | When |
|---|---|
| 400 | Validation failed, with per-field messages |
| 401 | No token, or a bad or revoked token |
| 403 | Your role can't do this |
| 404 | Not found |
| 409 | Duplicate email, stale edit, billing still opening, or a closed account |
| 429 | Rate limited, with `Retry-After` |
| 503 | A dependency (auth, billing) is down |

## Reliability details

- **Billing down when a patient is registered.** The patient is still saved, with billing status `PENDING`. The account opens automatically once billing is back, and the System page shows the waiting calls and their last error.
- **Kafka down.** Changes still succeed. Events wait in the outbox and are published in order later. Delivery is at-least-once, and both consumers drop repeats by event id.
- **Revoking access.** Disabling a user or changing their role stops their token within the gateway's cache window (`CARENET_TOKEN_CACHE_SECONDS`, 15 s by default). auth-service itself rejects it at once.
- **Double clicks.** The console sends an idempotency key with each charge and payment, so a retried request can't bill twice.

## Configuration

| Variable | Default | |
|---|---|---|
| `CARENET_PORT` | `4004` | Published gateway port |
| `CARENET_JWT_SECRET` | dev value in compose | HMAC key, 32 characters or more. **Change it for real use** |
| `CARENET_ADMIN_EMAIL` / `CARENET_ADMIN_PASSWORD` | `admin@carenet.local` / `carenet-admin` | First admin, created on an empty database |
| `CARENET_DEMO_USERS` | `true` | Adds the staff and viewer demo accounts |
| `CARENET_OPEN_SIGNUP` | `true` | Allows self-registration of view-only accounts |
| `CARENET_TOKEN_MINUTES` | `480` | Token lifetime |
| `CARENET_BCRYPT_COST` | `12` | |
| `CARENET_LOGIN_ATTEMPTS` / `CARENET_LOGIN_WINDOW` | `5` / `300` s | Failed logins allowed per client and email |
| `CARENET_RATE_LIMIT` | `600` | Requests per minute per address at the gateway |
| `CARENET_DB_PASSWORD` / `CARENET_DB_ROOT_PASSWORD` | dev values | Service logins and the Postgres superuser |
| `CARENET_SMTP_HOST`, `_PORT`, `_USER`, `_PASSWORD` | – | Real patient emails (e.g. Gmail with an app password, or any SMTP relay) |
| `CARENET_CLINIC_NAME` / `CARENET_MAIL_FROM` | `Carenet Clinic` | Used in emails |
| `CARENET_TIMEZONE` | `Asia/Kolkata` | Decides "today" and the analytics days |

To work on the console without rebuilding the gateway image, start the stack with the dev override and copy your edits in:

```bash
docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d --wait
scripts/sync-console.sh        # run again after each change to services/gateway/src/main/resources/static
```

To debug patient-service from an IDE, uncomment the `JAVA_TOOL_OPTIONS` line in `docker-compose.yml`, publish port 5005 and attach a remote debugger.

## Feature map

[FEATURES.md](FEATURES.md) maps each feature of the reference patient management microservices to where Carenet implements it and how it was tested.

## Tests

```bash
./mvnw test                                   # 42 tests, no Docker needed
docker compose up -d --build --wait
./mvnw -Pit verify -pl integration-tests      # end-to-end through the running stack
```

The tests run without Docker. They cover:

- **billing:** real gRPC server, idempotency, 40 concurrent charges, closed accounts and status codes;
- **auth:** login, rate limits, revocation and admin rules;
- **patients:** validation, roles, search and paging, versioned edits, and billing and Kafka outages with recovery, against a fake gRPC billing server;
- **analytics:** duplicates, late events, timezone buckets and no PII;
- **notifications:** dedupe, retries, give-up, resend, and no-SMTP mode;
- **gateway:** token checks against a fake auth, header stripping, caching, the 503 path and rate limits.

The end-to-end suite takes one patient through all six services: REST, gRPC, both Kafka consumer groups, edits, billing and removal. It also checks that disabling a user locks them out through the gateway.

## Stack

Java 21 and Spring Boot 4 (Web MVC, Data JPA, Security with an OAuth2 resource server, Kafka, Mail, Actuator). Spring Cloud Gateway (WebFlux) is the edge. gRPC-Java and Protobuf define the billing contract and the event schema in `contracts/`. Apache Kafka 3.9 runs in KRaft mode, with PostgreSQL 16 for storage, Flyway for migrations and springdoc-openapi for API docs. The console is vanilla JS.

## License

MIT
