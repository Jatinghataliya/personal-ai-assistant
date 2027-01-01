# Personal AI Assistant

A Java 21, Spring Boot multi-module project for a personal AI assistant. It includes Keycloak-backed web authentication and the M9 conversation and user-message persistence vertical slice; assistant response generation remains future work.

## Technology stack

- Java 21
- Spring Boot 4.2.1
- Spring AI 2.1.1 (dependencies are present in the LLM Gateway; no model calls are implemented)
- Spring Cloud 2026.0.1
- Maven multi-module build
- React, TypeScript and Vite frontend with Keycloak authentication foundation

## Repository structure

```text
personal-ai-assistant/
├── backend/
│   ├── api-gateway/
│   ├── identity-service/
│   ├── communication-service/
│   ├── ai-orchestration-service/
│   └── llm-gateway/
├── contracts/
│   ├── asyncapi/
│   ├── json-schema/
│   └── openapi/
├── docs/
│   ├── architecture/
│   └── development/
├── frontend/
│   └── web/                 # React + TypeScript application
├── infrastructure/docker/
├── .github/workflows/build.yml
└── pom.xml
```

## Backend services

| Service | Port | Responsibility boundary |
|---|---:|---|
| API Gateway | 8080 | Validates Keycloak access tokens and routes Identity and platform APIs. |
| Identity Service | 8081 | Validates Keycloak access tokens and manages application profiles, lifecycle, roles and current authorization state. |
| Communication Service | 8082 | Owns conversation and message persistence, conversation ownership and message ordering. |
| AI Orchestration Service | 8083 | Orchestration service application shell; workflows and agents are not implemented. |
| LLM Gateway | 8084 | LLM integration service shell; provider calls are not implemented. |

Each service exposes Actuator health and info endpoints. Health details are hidden.

## Prerequisites

- JDK 21
- Git

The Maven Wrapper downloads and runs the configured Maven distribution. A separate Maven installation is not required.

## Local infrastructure (Phase 1 M1)

Docker Desktop or another Docker Engine with Compose v2 is required. From the repository root, copy `.env.example` to `.env` and set unique disposable passwords for local use. `.env` is ignored by Git; never put production credentials there.

```powershell
Copy-Item .env.example .env
# Edit .env and set all password values before starting
docker compose -f infrastructure/docker/docker-compose.yml up -d
docker compose -f infrastructure/docker/docker-compose.yml ps
```

The local stack binds only to loopback: PostgreSQL with pgvector at `localhost:5432`, RabbitMQ AMQP at `localhost:5672`, management UI at `localhost:15672` and Prometheus metrics at `localhost:15692`, and Keycloak at `localhost:8180`. Keycloak readiness is `http://localhost:9000/health/ready`; local realm discovery is `http://localhost:8180/realms/personal-assistant-local/.well-known/openid-configuration`. The first startup creates separate `personal_assistant` and `keycloak` databases. Database initialization scripts run only on an empty PostgreSQL volume, so changing credentials in `.env` does not update an existing volume. M3 also requires distinct random values for `KEYCLOAK_IDENTITY_ADMIN_CLIENT_SECRET` and `IDENTITY_BOOTSTRAP_TOKEN`; keep both only in ignored `.env` and the Identity host process environment.

Stop containers and preserve local data with `docker compose -f infrastructure/docker/docker-compose.yml down`. Adding `-v` removes the named database and broker volumes and permanently deletes their local data. Keycloak uses development mode and must stay local.

## Database ownership and Flyway (Phase 1 M2)

Identity and Communication share the M1 `personal_assistant` database but have separate schemas and credentials. `identity_migrator` owns `identity`; `identity_runtime` receives business-table DML there. `communication_migrator` owns `communication`; `communication_runtime` receives business-table DML there. Runtime roles cannot access Flyway history tables. Each service runs Flyway with its own migration credentials and JDBC with its runtime credentials. Neither service role can access the other schema or Keycloak's separate database. The PostgreSQL bootstrap account is used only by infrastructure initialization.

On an existing M1 PostgreSQL volume, set the four service role passwords in ignored `.env`, then safely apply the role/schema setup without deleting data:

```powershell
docker compose -f infrastructure/docker/docker-compose.yml up -d postgres
docker compose -f infrastructure/docker/docker-compose.yml exec -T postgres bash /docker-entrypoint-initdb.d/02-configure-application-roles.sh
```

On a fresh empty volume, both PostgreSQL initialization scripts run automatically. They do not rerun when `.env` changes. Never use `docker compose down -v` to apply an upgrade.

Load local `.env` values into the current PowerShell process without printing them, then start either service. Flyway runs automatically at service startup and fails startup if its migration fails.

```powershell
Get-Content .env | ForEach-Object {
    if ($_ -match '^\s*([^#=\s]+)\s*=(.*)$') {
        [Environment]::SetEnvironmentVariable($matches[1], $matches[2], 'Process')
    }
}
.\mvnw.cmd -pl backend\identity-service spring-boot:run
.\mvnw.cmd -pl backend\communication-service spring-boot:run
```

Migration locations are `backend/identity-service/src/main/resources/db/migration/` and `backend/communication-service/src/main/resources/db/migration/`; each has its own schema-local Flyway history table. Run the PostgreSQL permission/migration integration tests with Docker Engine available:

```powershell
.\mvnw.cmd -pl backend\identity-service,backend\communication-service -am verify
```

The Testcontainers suites use the same pinned PostgreSQL 17/pgvector image as Compose. They check the real bootstrap scripts, migration constraints/indexes, allowed DML, denied DDL/cross-schema/Keycloak access, failed startup, repeated startup and a prior-version upgrade fixture.

## Identity Service (Phase 1 M3)

Identity validates bearer access tokens using the configured Keycloak OIDC issuer discovery/JWKS and requires the `assistant-api` audience. It identifies an application profile using the exact `(issuer, subject)` pair and a separate internal UUID. First login never creates a profile or grants OWNER/ADMIN. The Identity database owns account status and roles; the confidential Keycloak Admin client projects account enabled state and client roles using a durable retry outbox and one-minute reconciliation.

After setting local secrets in `.env`, load environment values into the current PowerShell process using the block above and start the service:

```powershell
.\mvnw.cmd -pl backend\identity-service spring-boot:run
```

To bootstrap locally, use the Keycloak Admin Console to create one named user and require a password update. Copy that Keycloak user’s subject/ID and call the one-time bootstrap endpoint from PowerShell without printing the token:

```powershell
$bootstrapBody = @{ subject = '<Keycloak user subject>' } | ConvertTo-Json
Invoke-RestMethod -Method Post `
  -Uri 'http://localhost:8081/api/v1/identity/bootstrap/owner' `
  -Headers @{ 'X-Identity-Bootstrap-Token' = $env:IDENTITY_BOOTSTRAP_TOKEN } `
  -ContentType 'application/json' -Body $bootstrapBody
```

The endpoint verifies the enabled Keycloak account, explicitly grants OWNER, records the bootstrap action, and refuses to run when an active OWNER already exists. Rotate/remove the bootstrap token after use. `GET /api/v1/identity/me` returns the active profile. `GET /api/v1/identity/me/authorization` returns authoritative current status and roles for the token subject; M4 services must cache that response for no more than 30 seconds and fail closed for sensitive operations when it cannot be checked. Profile and account/role administration require an active OWNER. OWNER and ADMIN grants require an approval reference; revocations remain available without one. Account linking and email-based merging are not supported.

## API Gateway and backend authentication (Phase 1 M4)

The Gateway routes `/api/v1/identity/**`, `/api/v1/conversations/**`, `/api/v1/messages/**`, `/api/v1/ai/**` and `/api/v1/llm/**` to the local services. It and every backend independently validate Keycloak JWT signature, issuer, time/expiry and `assistant-api` audience. Direct backend calls therefore also require a bearer token. Health endpoints and only `POST /api/v1/identity/bootstrap/owner` are exempt from edge bearer authentication; Identity still requires its separate bootstrap token. The Gateway strips caller-provided identity headers. It accepts the configured `WEB_ALLOWED_ORIGIN` (default `http://localhost:5173`) without cookie credentials and applies a 2-second connection timeout and 5-second response timeout. It does not retry writes. When business APIs are added, each service must enforce authorization and ownership using Identity's authoritative status and role endpoint with the documented 30-second account / 1-minute privileged-role / 5-minute ordinary-role cache limits.

## RabbitMQ messaging foundation (Phase 1 M5)

`backend/messaging-support` contains the reusable AMQP 0.9 publisher, event envelope, durable shared exchanges and dead-letter queue, bounded listener retry configuration, and an idempotency-dispatch SPI. The event JSON Schema lives at `contracts/events/event-envelope.schema.json`. No application module publishes or consumes a business event yet; outbox/inbox storage is deferred until a real database-backed flow needs it. The first proposed later flow is `ConversationCreated` from Communication Service to AI Orchestration after the conversation APIs define the effect. Identity account status remains authoritative and does not depend on event delivery.

Run the messaging contract and RabbitMQ integration tests with Docker:

```powershell
.\mvnw.cmd -pl backend\messaging-support test
```

## Build and test

From the repository root:

```powershell
.\mvnw.cmd clean verify
```

The same command is run by GitHub Actions on pushes and pull requests.

## Run a service

Run these commands from the repository root:

```powershell
.\mvnw.cmd -pl backend\api-gateway spring-boot:run
.\mvnw.cmd -pl backend\identity-service spring-boot:run
.\mvnw.cmd -pl backend\communication-service spring-boot:run
.\mvnw.cmd -pl backend\ai-orchestration-service spring-boot:run
.\mvnw.cmd -pl backend\llm-gateway spring-boot:run
```

Each service has an isolated context-load test and can be built with Maven using its module selector. The local service ports and health URLs are:

| Service | Port | Health URL |
|---|---:|---|
| API Gateway | 8080 | `http://localhost:8080/actuator/health` |
| Identity Service | 8081 | `http://localhost:8081/actuator/health` |
| Communication Service | 8082 | `http://localhost:8082/actuator/health` |
| AI Orchestration Service | 8083 | `http://localhost:8083/actuator/health` |
| LLM Gateway | 8084 | `http://localhost:8084/actuator/health` |

The info endpoint is available at `/actuator/info` on the same port.

## Observability and telemetry (Phase 1 M6)

The optional `observability` Compose profile runs Prometheus, Grafana and the OpenTelemetry Collector. It scrapes the five host-run services over OAuth2 client credentials from the local Keycloak realm and scrapes RabbitMQ's Prometheus plugin on the Compose network. Service `/actuator/prometheus` endpoints require a valid Keycloak bearer token; only health endpoints are public. Metrics include HTTP request count/latency, JVM and Hikari pool signals, plus RabbitMQ queue depth and unacknowledged messages. A provisioned Grafana dashboard presents these signals.

Set `PROMETHEUS_OAUTH_CLIENT_SECRET` and `GRAFANA_ADMIN_PASSWORD` in ignored `.env`; the realm client uses the same `assistant-api` audience required by the services. For local infrastructure, start the optional profile with:

```powershell
docker compose --env-file .env -f infrastructure/docker/docker-compose.yml --profile observability up -d
```

Grafana is at `http://localhost:3000`, Prometheus at `http://localhost:9090`, and the Collector accepts OTLP/HTTP on `http://localhost:4318`; all bind to loopback. The Collector has a Compose health check against its health extension. Services still run from Maven as shown above. Liveness and readiness are available at `/actuator/health/liveness` and `/actuator/health/readiness` on each service. Readiness includes the database for Identity and Communication and RabbitMQ for Communication and AI Orchestration; liveness stays independent of those dependencies.

Micrometer tracing uses W3C trace-context propagation. OTLP span export is disabled by default (`TRACING_EXPORT_ENABLED=false`); set it to `true` in ignored `.env` after starting the optional profile to send spans to `http://localhost:4318/v1/traces`. The Collector currently uses its `nop` exporter: it receives spans and discards them. No trace storage or UI is configured, so complete traces cannot be queried yet; selecting a trace backend remains an explicit architecture decision. Service console logs use Spring Boot ECS JSON and a shared redactor for common credential forms, JWTs and email addresses. Never log request bodies, prompts, personal content or raw SQL parameters; redaction is defense in depth, not permission to log them.

## Integration hardening (Phase 1 M7)

Run the complete Maven reactor, including PostgreSQL and RabbitMQ Testcontainers suites, with Java 21 and Docker available:

```powershell
.\mvnw.cmd clean verify
```

The event envelope is validated against `contracts/events/event-envelope.schema.json`, including required-field/type failures and forward-compatible unknown optional fields. Publisher tests cover negative confirmation, confirmation timeout and broker connection failure. Identity JWT tests cover malformed/expired/wrong issuer/wrong audience/invalid signature and a new JWKS key ID; Gateway tests cover bearer-only access, header sanitization, CORS, correlation/trace propagation and downstream timeout/no write retry. No real Google/OpenAI/Ollama credentials are used.

To start and smoke-check local infrastructure after setting disposable values in ignored `.env`:

```powershell
.\infrastructure\docker\smoke-test.ps1
# Once all five host-run service processes are up:
.\infrastructure\docker\smoke-test.ps1 -CheckServices
# Optional Prometheus, Grafana and Collector checks:
.\infrastructure\docker\smoke-test.ps1 -Observability
```

The script checks Compose validity and loopback port bindings, PostgreSQL database separation/health, RabbitMQ health/management, and Keycloak discovery/JWKS. Service health and the optional telemetry profile are opt-in checks. Service migrations are exercised by Maven Testcontainers suites, not by a database-volume reset. Operational procedures and limits are in [backup and restore](docs/operations/backup-and-restore.md), [RabbitMQ dead-letter and replay](docs/operations/rabbitmq-dead-letter-and-replay.md), [Keycloak key rotation](docs/operations/keycloak-key-rotation-and-recovery.md), and [troubleshooting](docs/operations/troubleshooting.md). A disposable database archive round trip is recorded in the backup runbook; a service-level disaster-recovery drill and business-message replay are not yet exercised because the repository has no business consumer or message effect to recover.

## Frontend foundation and authentication (M8)

The Vite app is in `frontend/web` and runs at `http://localhost:5173`. Copy `frontend/web/.env.example` to `frontend/web/.env.local`; it contains only public local OIDC and API settings. Do not add client secrets or credentials to Vite variables.

```powershell
cd frontend/web
npm ci
npm run dev
```

The browser uses Keycloak Authorization Code + PKCE through the public `personal-assistant-web` client. Access and refresh tokens live in an explicit in-memory OIDC user store. A separate session state store keeps only temporary authorization state and the PKCE verifier across the top-level redirect. After a full reload the app starts authorization again; an active Keycloak SSO session can restore the user. The app calls `GET /api/v1/identity/me/authorization` and `GET /api/v1/identity/me` through the Gateway, and displays only Identity-owned role data. The OWNER bootstrap remains an operator task and is never exposed to the browser.

M9 provides authenticated conversation creation, listing, retrieval, rename and delete, plus USER-message persistence and history. Communication Service independently validates Keycloak JWTs and asks Identity Service for current account authorization before every operation; it scopes all queries to the resolved application user. Conversations and messages persist in PostgreSQL's service-owned `communication` schema. Message deletion cascades when a conversation is deleted. No assistant reply is generated or fabricated. Projects remain unavailable and account details remain read-only. See [the Communication Service guide](backend/communication-service/README.md) and [the conversation OpenAPI contract](contracts/openapi/communication-v1.yaml).

Run the frontend checks independently:

```powershell
npm run lint
npm test
npm run build
```

GitHub Actions keeps the Maven `verify` job and runs a separate Node 24 frontend job using `npm ci`, lint, tests and a production build.
