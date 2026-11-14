# Feature map

This file lists every feature of the reference design Carenet was built to cover: patient management as Spring Boot microservices (auth, patients, billing over gRPC, analytics and notifications on Kafka, and a Spring Cloud Gateway). For each feature it shows where Carenet implements it and how it was tested.

Tests are marked:
- **T**: `./mvnw test` (42 tests, no Docker needed);
- **E**: the end-to-end suite against the running stack (`./mvnw -Pit verify -pl integration-tests`, 3 tests);
- **B**: checked by hand in the web console;
- **A**: checked by hand against the live API, or by a failure drill on the running stack.

## Services

| Reference feature | In Carenet | Tested |
|---|---|---|
| **Auth:** `POST /auth/login`, `/auth/register`, `GET /auth/validate`; BCrypt; JWT with the role as a claim | Same endpoints. BCrypt, HS256 JWTs, and roles `ADMIN`, `STAFF` and `VIEWER`. Sign-up is off unless `CARENET_OPEN_SIGNUP=true`, and then creates viewers | T, E, A |
| Admin user seeded with `data.sql` | Demo admin, staff and viewer accounts are seeded on startup. Without `CARENET_ADMIN_PASSWORD` the admin gets a random password, printed once | A, B |
| — | User management (`/auth/users`): create, rename, change role, disable, reset password. Any of these revokes the user's tokens (tokens carry a version). An admin can't demote themselves or remove the last admin. `PUT /auth/password` for your own password. Failed logins are limited per client and per email | T, E, B |
| **Patients:** CRUD with Bean Validation | Same, plus search, paging, sorting, unique emails ignoring case and versioned edits (`409` on a stale save). Write roles are checked before the body is validated, so a viewer gets `403`, not field errors | T, E, B |
| Creating a patient calls Billing over gRPC | Each create, rename or delete writes a billing task in the same database transaction. Tasks run over gRPC right away and are retried with backoff (5 s up to 5 min) while billing is down | T, E, A |
| Patient events published to Kafka as Protobuf | Events go into an **outbox** in the same transaction and are sent to Kafka in order once it is reachable. `patient_event.proto` is shared by producer and consumers | T, E, A |
| **Billing** over gRPC only: `CreateBillingAccount(patient_id, name, email)` | No REST API. `CreateBillingAccount` (idempotent per patient), `GetBillingAccount`, `AddCharge`, `RecordPayment`, `CloseBillingAccount`, and the standard gRPC health service. Money is stored in paise, every change is a ledger entry, and idempotency keys stop double charges | T, E, A |
| — | Patient-service fronts the ledger for the console: charges, payments (cash, card, UPI, insurance, bank transfer) and statements | T, E, B |
| **Analytics:** Kafka consumer in its own group | Group `analytics`. Reports current patients, registrations and removals per day (in the clinic's timezone), age groups, gender split, top registering staff and recent activity. Stores no names or emails, ignores redelivered events and never lets a late update overwrite a newer one | T, E, B |
| **Notifications:** Kafka consumer in a separate group, built for email | Group `notifications`. Sends a welcome, a "details changed" notice and a "record closed" notice, at most once per event, with up to 5 retries and a resend button. Without SMTP, messages are recorded as "logged" | T, E, B |
| **Gateway:** the only public port (4004), JWT check before routing | Same port. It checks the token with auth-service (cached briefly, `CARENET_TOKEN_CACHE_SECONDS`, default 15), removes client-sent `X-User-*` headers and passes the caller on, never forwards `Authorization`, replaces `X-Forwarded-For`, rate-limits each client and adds security headers | T, A |
| One PostgreSQL per service | One PostgreSQL server with a separate database and login per service (`infra/postgres-init.sh`). Flyway manages every schema (the reference used `ddl-auto=update`) | E |
| Status codes 200, 201, 401, 403, 422 | Same meanings, with one error shape across services. Validation errors are `400` with field messages | T, E |
| Swagger UI | OpenAPI descriptions through the gateway at `/auth/v3/api-docs` and `/patients/v3/api-docs` | A |

## Failure drills on the running stack

| Drill | Result | Tested |
|---|---|---|
| Billing down while a patient is created | The patient is saved with billing `PENDING`, and the account opens on the automatic retry. The end-to-end test allows for this, since a cold billing service can miss the first call | A, E |
| Kafka down | Events wait in the outbox and are delivered in order when Kafka returns | A, T |
| A service container recreated | The gateway follows the new address (short DNS cache) | A |

## Console (served by the gateway)

| Screen | What it covers | Tested |
|---|---|---|
| Sign in | Email and password, optional sign-up | B |
| Patients | List, search, sort, create and edit with field errors, removal (admin only, with a confirm dialog) | B |
| Patient page | Details, billing account, charges and payments, statement | B |
| Dashboard | Analytics figures and recent activity | B |
| Notifications | Every email with its status, plus resend | B |
| System | Backlog of billing tasks and outbox events, with a retry action | B |
| Users (admin only) | Create users, change role, disable, reset password | B |
| Account | Your role and what it allows; change password (other sessions are signed out) | B |
| Viewer role | Every screen is read-only: no create, edit, charge, resend or remove buttons | B |
| Responsive layout | Every screen checked at 390 px with no sideways scroll | B |

## Tooling and deployment

| Reference | In Carenet | Tested |
|---|---|---|
| `api-requests/` HTTP files, `grpc-requests/` grpcurl calls | `api-requests/{auth,patients,billing,reports}.http` and `grpc-requests/README.md` | A |
| Integration tests module | `integration-tests`: one patient through all six services, plus disabling a user locks them out through the gateway | E |
| Docker Compose for all services and Kafka (KRaft) | Same: 9 containers in about 2 GB, Kafka in KRaft mode | A |
| Remote debugging on port 5005 | A commented `JAVA_TOOL_OPTIONS` line in `docker-compose.yml` | — |
| CloudFormation on LocalStack (ECS, MSK, RDS, ALB) | Not built. The reference's templates were not part of the working app, and nothing here depends on AWS | — |
