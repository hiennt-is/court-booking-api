# Court Booking API

Small sports courts and meeting rooms often take bookings over chat or phone, which leads to double bookings.
This REST API lets users book a court by time slot and guarantees that **two people can never book the same slot**.

> Work in progress. Done: JWT auth, courts (CRUD, filters, image upload), bookings with
> double-booking protection, async email notifications, auto-cancel of unconfirmed bookings,
> Docker image, and 103 automated tests. Next: deployment on AWS (EC2, RDS, S3) with CI/CD.

Code walkthrough (Vietnamese): [docs/CODEBASE_GUIDE.md](docs/CODEBASE_GUIDE.md) · AWS deployment guide: [docs/DEPLOY_AWS.md](docs/DEPLOY_AWS.md)

## Tech stack
Java 21 · Spring Boot 4 · Spring Security + JWT · Spring Data JPA · PostgreSQL · Flyway ·
springdoc-openapi · JUnit 5 + Mockito + Testcontainers · Docker · Nginx · GitHub Actions ·
AWS (EC2, RDS PostgreSQL, S3, IAM roles, SSM Parameter Store)

## Features
- **Auth:** register, login, refresh token rotation, logout; roles USER and ADMIN; brute-force
  protection (5 failures per email+IP, 20 per IP, 50 per email lock login for 15 min, HTTP 429;
  an attacker can only lock their own machine, not the real owner)
- **Courts:** CRUD (ADMIN), public listing with paging and filters, image upload (magic-byte checked);
  a court cannot be deleted, or have its hours shrunk, while it has upcoming bookings (409)
- **Bookings:** book by date and hour, cancel, my bookings; ADMIN confirms or rejects
- **Availability:** hourly slots for a day, each `AVAILABLE`, `BOOKED` or `PAST`
- **No double booking:** row lock plus a PostgreSQL exclusion constraint (see below)
- **Emails:** sent asynchronously, only after the transaction commits
- **Auto-cancel:** PENDING bookings not confirmed within 15 minutes release their slot

## Run locally
Requirements: JDK 21 and Docker.

**Option A: app from your IDE or terminal** (fast feedback while coding)
```bash
docker compose up -d          # PostgreSQL on 5432, Mailpit on 1025 (SMTP) / 8025 (web UI)
./mvnw spring-boot:run        # Windows: mvnw.cmd spring-boot:run
```

**Option B: everything in containers** (as it runs in production)
```bash
docker compose --profile app up -d --build    # app + PostgreSQL + Mailpit
```
The image is a multi-stage build (JDK to build, JRE to run) and runs as a non-root user.

- Swagger UI: http://localhost:8080/swagger-ui.html
- Health: http://localhost:8080/actuator/health
- Caught emails: http://localhost:8025

If port 8080 is busy, run with `SERVER_PORT=8081` (PowerShell: `$env:SERVER_PORT=8081`),
or `APP_PORT=8081` for option B.

A default admin account is created on first start: `admin@courtbooking.local` / `Admin@123`
(override with `ADMIN_EMAIL` / `ADMIN_PASSWORD`).

## Configuration
All secrets come from environment variables; the defaults are for local development only.

| Variable | Default |
|---|---|
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | local docker-compose database |
| `JWT_SECRET` | dev key (Base64, ≥ 256 bits). **Must be changed in production.** |
| `JWT_ACCESS_TTL` / `JWT_REFRESH_TTL` | `15m` / `7d` |
| `MAIL_HOST` / `MAIL_PORT` | `localhost` / `1025` |

## Auth design
- **Access token:** a signed JWT (HS256), valid 15 minutes, sent as `Authorization: Bearer <token>`.
- **Refresh token:** a random opaque string, valid 7 days. Only its SHA-256 hash is stored in the DB.
  Each refresh **rotates** the token (the old one is deleted), and logout revokes it.
- Public registration always creates `USER` accounts; `ADMIN` is seeded from configuration.

| Method | Path | Auth |
|---|---|---|
| POST | `/api/auth/register` | public |
| POST | `/api/auth/login` | public |
| POST | `/api/auth/refresh` | public (needs refresh token) |
| POST | `/api/auth/logout` | bearer |
| GET | `/api/auth/me` | bearer |

## Error format
Every error returns the same JSON shape:

```json
{
  "timestamp": "2026-11-26T07:58:59Z",
  "status": 400,
  "error": "Bad Request",
  "message": "Validation failed",
  "path": "/api/auth/register",
  "fieldErrors": { "email": "must be a well-formed email address" }
}
```

## Technical challenge: no double booking
When several people book the same court and hour at the same moment, exactly one must win.
Two layers make this hold:

1. **Application:** `BookingService.create` runs in a transaction that first locks the court row
   (`SELECT ... FOR UPDATE`). Requests for the same court queue up; the first inserts, the others
   then see the overlap and get **409 Conflict**. Requests for different courts are not blocked.
2. **Database:** a PostgreSQL exclusion constraint makes overlapping active bookings impossible,
   even if application code is bypassed or buggy:
   ```sql
   EXCLUDE USING gist (court_id WITH =, tstzrange(start_time, end_time, '[)') WITH &&)
   WHERE (status <> 'CANCELLED')
   ```

**Proof** (`BookingConcurrencyIntegrationTest`, real PostgreSQL via Testcontainers):
10 threads book the same slot at the same instant → **1 succeeds, 9 get 409**, and the table
holds exactly one booking. With the lock removed, the database still blocks the double booking,
but the losing transactions fail with deadlocks instead of a clean 409. The lock is what gives
users a proper answer.

## Tests
```bash
./mvnw verify    # 103 tests; integration tests start their own PostgreSQL in Docker (Testcontainers)
```

| Kind | Examples |
|---|---|
| Unit (Mockito, no DB) | `BookingServiceTest` (business rules, frozen clock), `AuthServiceTest` (token rotation), `CourtServiceTest` |
| Integration (Testcontainers) | `BookingConcurrencyIntegrationTest` (10-thread race, DB constraint), `BookingApiIntegrationTest` (full HTTP flow with JWT), `BookingSideEffectsIntegrationTest` (email after commit on a background thread, auto-cancel) |
| Security-focused | `ImageTypeTest` (magic bytes), `LocalStorageServiceTest` (path traversal), `JwtServiceTest` (expired or forged tokens) |

Docker must be running for the integration tests; `docker compose` does not need to be up.

## Deployment (AWS)
```
Internet ─HTTPS─► Nginx (Let's Encrypt) ─► Spring Boot on EC2 ─► RDS PostgreSQL (private)
                                                         └──────► S3 (private, presigned URLs)
GitHub Actions ─OIDC─► IAM role ─SSM Run Command─► EC2 runs deploy/scripts/deploy.sh
```
- **No SSH port and no AWS access keys anywhere:** the server is reached with Session Manager,
  GitHub Actions gets short-lived credentials through OIDC, and the app uses the EC2 instance role.
- **Secrets** (DB password, JWT key, admin password) live in SSM Parameter Store as SecureString and
  are loaded at deploy time; the `prod` profile refuses to start without them.
- **Pipeline:** tests (incl. Testcontainers) → Docker image to GHCR (`sha-<commit>` and `latest`)
  → deploy through SSM → HTTPS smoke test.

Step-by-step setup: [docs/DEPLOY_AWS.md](docs/DEPLOY_AWS.md). Files: [deploy/](deploy), [.github/workflows/ci-cd.yml](.github/workflows/ci-cd.yml).
