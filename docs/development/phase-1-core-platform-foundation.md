# Phase 1 — Core Platform Foundation

**Status:** Phase 1 specification; Keycloak is approved as the local OIDC provider. M1 Compose and M2 schema/Flyway artifacts are present; container runtime acceptance remains pending a working Docker Engine.
**Baseline inspected:** repository and architecture documents present on 2026-12-31.  
**Scope:** foundations for five existing backend modules plus the approved minimal sign-in and conversation/chat vertical slice. New domain services and Temporal workflows remain out of scope.

## 1. Architecture overview

Establish a local service-owned platform using one PostgreSQL server and RabbitMQ. Each service owns its schema, migrations, runtime credentials, and business authorization. REST is the default synchronous interface. RabbitMQ carries asynchronous domain events where asynchronous delivery is needed; it is not a request/response substitute. The API Gateway is the only intended public backend entry point. The approved first vertical slice is sign-in plus conversation/chat; Temporal is not needed and remains in the later workflow phase.

```mermaid
flowchart LR
    Browser[React browser client] -->|OIDC Authorization Code + PKCE| KC[Keycloak]
    Browser -->|Bearer access token / REST| Gateway[API Gateway / BFF]
    Gateway -. discovery and JWKS validation .-> KC
    Gateway -->|account profile / lifecycle APIs| Identity[Identity Service]
    Gateway -->|conversation APIs| Communication[Communication Service]
    Gateway -->|assistant request APIs| Orchestration[AI Orchestration Service]
    Identity -->|minimal Admin API for user/role projection| KC
    Communication -. discovery and JWKS validation .-> KC
    Orchestration -. discovery and JWKS validation .-> KC
    LLM -. discovery and JWKS validation .-> KC
    Orchestration -->|provider-neutral REST| LLM[LLM Gateway]
    KC -->|private auth database| KCDB[(Keycloak database)]
    Identity -->|identity schema| PG[(Application PostgreSQL + pgvector)]
    Communication -->|communication schema| PG
    Orchestration -->|orchestration schema if needed| PG
    LLM -->|llm schema if needed| PG
    Identity -. owned events .-> MQ[(RabbitMQ)]
    Communication -. owned events .-> MQ
    Orchestration -. owned events .-> MQ
    LLM -. owned events .-> MQ
    Apps[Five services] -. metrics and traces .-> OTel[OpenTelemetry SDK / Collector]
    OTel -.-> Obs[Prometheus / Grafana / approved trace and log stores]
```

Keycloak owns authentication credentials, password policy, login sessions, token issuance, signing keys and Google identity federation. Identity Service owns application profiles, account lifecycle and application-specific role policy/assignments. Keycloak’s role claims, when used, are a projection of Identity-managed assignments, not a separate role-administration surface. Compose runs Keycloak locally alongside PostgreSQL and RabbitMQ; developers can run Java services from Maven Wrapper. No real Google credentials are needed for local sign-in.

## 2. Component responsibilities

| Component | Phase 1 responsibility | Boundary |
|---|---|---|
| Keycloak | OIDC provider, local credentials/password policies/sessions, token issuance/signing/JWKS, realm and client configuration, Google federation when enabled | Owns authentication secrets and sessions; app services never administer credentials. |
| API Gateway | Browser routes, Keycloak OIDC/JWT validation, request limits, CORS/CSRF boundary, correlation, edge errors, routing | No business tables/provider secrets; owners repeat authorization. |
| Identity Service | Application user profiles, account lifecycle, application-specific role assignments, Keycloak subject mapping and controlled role-claim projection | Does not own passwords, login sessions, refresh tokens, signing keys or Google federation. |
| Communication Service | Conversation/message persistence for the chat slice; later email/thread capability | Owns communication schema and migrations; does not query Identity tables. |
| AI Orchestration Service | Request coordination/status boundary; may stay a thin shell until AI execution is approved | Owns future orchestration metadata, not Temporal internal state. |
| LLM Gateway | Provider-neutral model boundary/configuration; provider calls stay disabled until separately approved | Owns future invocation/usage metadata; no credentials to other schemas. |
| PostgreSQL | One local server, service-owned schemas/roles; pgvector available for later approved use | No cross-service foreign keys, table reads, or writes. |
| RabbitMQ | Durable exchanges/queues, explicit bindings, bounded retry and dead-letter handling | At-least-once delivery; no exactly-once effect assumption. |
| Compose | Local infrastructure lifecycle, health checks, named volumes, loopback-only ports | Local dev only; not a production HA topology. |
| Observability | Safe metrics, traces, service health and failure signals | Excludes secrets/private content by default. |

## 3. Dependency diagram and communication rules

```mermaid
flowchart TD
    FE[React client] -->|OIDC code + PKCE| KC[Keycloak]
    FE -->|Bearer JWT| GW[API Gateway]
    GW -. OIDC discovery / JWKS .-> KC
    GW --> ID[Identity Service: app profiles and roles]
    GW --> COM[Communication Service]
    GW --> ORCH[AI Orchestration Service]
    ORCH --> LLM[LLM Gateway]
    ID -->|Admin API, restricted| KC
    ID --> DB[(Application PostgreSQL)]
    COM --> DB
    ORCH --> DB
    LLM --> DB
    KC --> KCDB[(Keycloak-owned database)]
    ID --> BUS[(RabbitMQ)]
    COM --> BUS
    ORCH --> BUS
    LLM --> BUS
```

- Browser APIs enter via Gateway. Browser redirects to Keycloak for login; app service ports are not public production ingress.
- Gateway and every backend resource server validate JWT signature, issuer, expiry and audience using Keycloak OIDC discovery/JWKS. Do not call Identity or Keycloak introspection on every API request.
- Identity uses Keycloak Admin API only for approved account provisioning/linking and app-role claim projection. Keep this credential server-side and least-privileged.
- Synchronous calls use REST, explicit connect/read/response timeouts and stable error envelopes. Add gRPC only for a measured need and a separately versioned protobuf contract.
- RabbitMQ is for events/asynchronous work, not login, ordinary reads, or operations requiring an immediate result.
- Retry safe transient operations with bounded exponential backoff and jitter; honor `Retry-After`. State changes need idempotency first. Never blindly retry an uncertain external side effect.
- Set a Gateway deadline and shorter child timeouts. Add circuit breakers/bulkheads around remote dependencies when those calls are introduced. On failure, return stable unavailable errors without rolling back already committed unrelated state.

## 4. Database ownership and proposed schemas

Use one PostgreSQL server locally, with an application database `personal_assistant` containing schemas `identity`, `communication`, `orchestration`, and `llm`, plus a separate `keycloak` database used only by Keycloak. M2 provisions `identity` and `communication`; orchestration and llm remain reserved and uncreated. Keycloak manages its own database; application migrations never touch it. These are ownership boundaries, not shared access. No cross-schema FKs: store owner-service UUIDs and resolve through APIs/events.

| Owner | Schema | Proposed tables / purpose | Runtime permissions |
|---|---|---|---|
| Identity Service | `identity` | M2: `user_profile` (UUID, Keycloak issuer+subject unique, optional email/display name, lifecycle status and timestamps); `app_role`; `user_role_assignment` (UUID, user/role, grant/revoke actors and timestamps) | `identity_migrator` owns schema and DDL; `identity_runtime` has DML and sequence-use only in this schema. No credential/session/token tables. |
| Communication | `communication` | M2: `conversation` (UUID, owner UUID, title/state/times/version); `message` (UUID, conversation/owner UUIDs, positive sequence, role, content, correlation UUID, timestamp) | `communication_migrator` owns schema and DDL; `communication_runtime` has DML and sequence-use only in this schema. No Identity-table lookup or cross-schema FK. |
| AI Orchestration | `orchestration` | Reserve. Add `request_run` / `task_execution` only when durable user-visible orchestration is approved | Own schema only; no Temporal system-schema access. |
| LLM Gateway | `llm` | Reserve. Future `model_invocation` metadata may store provider/model, latency, token count and outcome; no prompt bodies by default | Own schema only; provider keys are config secrets, not table data. |
| API Gateway | None | No business persistence; no Redis solely for a single local instance | No DB credentials. |
| Keycloak | Separate `keycloak` database | Keycloak-owned realm, client, identity-federation, session and signing-key metadata. No Identity Service/Flyway migrations. | Dedicated Keycloak DB role only; application migration/runtime roles cannot connect. PUBLIC database privileges are revoked. |
| Platform | `public` / extension namespace | Install `vector` once through controlled bootstrap if later needed; no Phase 1 vector tables | Bootstrap role only for DB/schema/extension setup. |

Every user-owned row includes `user_id`; every repository query constrains by authenticated owner. Add constraints for Keycloak `(issuer, subject)`, message ordering and idempotency key. Identity Service stores the stable Keycloak subject mapping, not authentication credentials or refresh tokens. Application roles are authoritative in Identity Service; any Keycloak client-role claim is a controlled token projection. Avoid message-content logs. Future `career`, `memory`, `governance`, `notification` and document tables are later ownership areas; do not create empty service modules or grant existing services access.

### Migration strategy

- Each module owns `src/main/resources/db/migration/` and its Flyway history. Use immutable ordered names such as `V1__create_identity_core.sql`; repair shared migrations forward, never edit applied files.
- Configure Flyway schema/default explicitly. A migration-owner credential runs DDL; a separate runtime credential gets schema-scoped DML only. Bootstrap schemas, roles and grants before migrations; no app uses the PostgreSQL superuser. Migrate one service at a time.
- Use expand/deploy/backfill/contract for rolling compatibility, even though local deployment is single instance.
- Test from empty DB and prior migration. Extension installation is platform/bootstrap work unless the chosen managed DB safely supports service-owned setup.

M2 credentials are distinct per service and purpose: `identity_migrator` / `identity_runtime` and `communication_migrator` / `communication_runtime`. The PostgreSQL bootstrap role initializes databases, roles, schemas and grants only; services never use it. The M1 `assistant_migrator` database owner remains a database-level owner and is not configured in either application. Each Spring Boot service passes its migrator username/password only to Flyway and its runtime username/password only to the JDBC datasource. Both use the existing `personal_assistant` database; Flyway is explicitly limited to the service schema and its named history table. Validation is enabled, baseline-on-migrate is disabled, clean is disabled, and schema creation is disabled so missing bootstrap is a startup error.

The runtime roles have `CONNECT` on `personal_assistant`, `USAGE` on their schema, DML on current/future business tables and sequence usage; they have no `CREATE` on schemas, no database `TEMP` privilege, and no grants in the other service schema. V1 explicitly revokes runtime access to its Flyway history table. Each migrator owns exactly one service schema and receives no `CREATEDB`/`CREATEROLE`; Flyway creates objects as that owner. The role bootstrap revokes database `PUBLIC` privileges and blocks all application roles from `keycloak`.

For an existing M1 volume, update ignored `.env` with the four new service-role passwords, then run `docker compose -f infrastructure/docker/docker-compose.yml up -d postgres` and `docker compose -f infrastructure/docker/docker-compose.yml exec -T postgres bash /docker-entrypoint-initdb.d/02-configure-application-roles.sh`. This idempotent role/schema/grant upgrade does not reset or delete the volume. The database creation script `01-create-databases.sh` and role script `02-configure-application-roles.sh` run automatically only during first initialization of an empty PostgreSQL volume; changing `.env` alone does not modify an existing database. Do not use `down -v` for an upgrade.

Migration files are under `backend/identity-service/src/main/resources/db/migration/` and `backend/communication-service/src/main/resources/db/migration/`. Normal service startup runs Flyway; schema history is `identity.identity_flyway_schema_history` or `communication.communication_flyway_schema_history`. Passwords remain environment values. Testcontainers tests apply the real init scripts to the same pinned pgvector/PostgreSQL 17 image and test migration success/failure, role isolation, constraints/indexes, repeat startup and a prior-version upgrade fixture.

## 5. RabbitMQ topology and contracts

Use durable topic exchange `assistant.events`. Routing keys use `<producer-domain>.<event-kebab-case>.v<major>`, e.g. `identity.user-created.v1` or `communication.conversation-created.v1`. Queue names identify consumer and purpose, e.g. `communication.conversation-index.v1`; bind only handled events. Avoid a catch-all queue.

| Item | Convention |
|---|---|
| Main exchange | `assistant.events`, topic, durable |
| Routing key | `identity.user-created.v1`; major version in key |
| Queue | `<consumer>.<purpose>.v<major>`, durable and consumer-owned |
| DLX | `assistant.events.dlx`, topic, durable; consumer-specific DLQ and restricted replay |
| Retry | Bounded TTL retry queues dead-letter back to source. No infinite hot loop; avoid a delay plugin unless simple TTL cannot meet an approved need. |
| Delivery | Persistent messages, publisher confirms, explicit ack after local commit |

The existing API spec proposes an envelope with `eventId`, `eventType`, `schemaVersion` (example `1.0`), `occurredAt`, `producer`, optional `userId`, aggregate identifiers, optional `workflowId`, `correlationId`, and `payload`. Retain that shape: routing key `v1` is major compatibility; `schemaVersion` is exact schema revision. Add `causationId` and trace context. Carry minimum identifiers/state; never credentials, full email/document bodies or secrets. Put schemas under `contracts/json-schema` and bindings in `contracts/asyncapi` before a production consumer exists.

Delivery is at least once. If a producer must atomically persist a state change and emit an event, use an outbox in that producer’s schema and publish after commit with confirms. Consumer inbox/processed-event uniqueness and local state update share one transaction. A duplicate is acknowledged after recognizing prior completion. Poison events go to DLQ with alert and redacted diagnostics; replay needs an operator procedure. Do not add outbox tables before a service emits events. Initial login/conversation calls need no event absent a downstream use.

### Versioning and idempotency

- Add fields compatibly; ignore unknown optional fields. Never change field meaning/type under the same major key. Breaking events get a new major key and a dual-publish/migration window.
- `eventId` is globally unique; consumer key is `(consumer_name, event_id)`. `correlationId` follows request; `causationId` links trigger; trace ID is not business identity.
- Mutating browser APIs accept `Idempotency-Key` where safe retry is supported. Scope to user+operation; persist request fingerprint/result for an approved window; return `409 IDEMPOTENCY_CONFLICT` if same key has a different payload. Retention/high-risk behavior needs approval.
- Ordering is not global. Use aggregate ID + sequence/version where conversation ordering matters, not arrival time.

## 6. Authentication and authorization

### Ownership boundaries

- **Keycloak** is the local OpenID Connect provider and sole owner of authentication credentials, password policy, login/SSO sessions, token issuance, refresh-token lifecycle, signing keys, OIDC discovery/JWKS and Google identity federation.
- **Identity Service** owns application user profiles, account lifecycle, application-specific role definitions/assignments, stable Keycloak `(issuer, subject)` mapping, and business-level identity APIs. It does not store passwords, Keycloak sessions, refresh tokens, signing keys or Google client secrets.
- **Gateway** performs edge token checks and routes auth/profile operations. **Every service** independently validates Keycloak JWTs and enforces its own permissions and resource ownership.

Identity’s application-role assignment store is authoritative. If access tokens carry app roles, Keycloak client-role claims are a projection managed only by Identity Service through a narrowly scoped Admin API client. A role change is effective only after Keycloak confirms the projection; failed projection remains visibly pending and is reconciled. Users never receive Keycloak realm/client administration rights. Keep access tokens short-lived to bound stale role/account claims; the exact maximum revocation window needs approval.

### OIDC request flow

1. React is registered as a **public OIDC client**; it has no client secret. The browser starts Authorization Code flow with PKCE `S256`, random `state`/`nonce`, and strict redirect allow-lists against Keycloak’s `authorization_endpoint`.
2. Keycloak authenticates a local user (with its own password policy) or, when configured later, federates to Google. Keycloak returns an authorization code. The browser exchanges it using the PKCE verifier at Keycloak’s token endpoint.
3. The browser sends the access token as `Authorization: Bearer` to Gateway. Configure a dedicated API audience/client scope so `aud` explicitly names this API; never accept a token issued for an unrelated client.
4. Gateway and each backend resource server load issuer metadata from the configured Keycloak discovery URL, validate JWT signature from JWKS, exact `iss`, `aud`, time claims and required scopes/roles. The JWT `sub` is the stable Keycloak subject; Identity maps `(iss, sub)` to application user UUID. No request trusts a caller-supplied user ID/header as identity.
5. Identity returns profile/account status and maintains app roles. Gateway applies coarse edge authorization; the owner service checks current account/role claims and resource ownership. For app roles projected into the token, fail role-management changes closed until the projection is confirmed.

### User bootstrap and account linking

- **Local bootstrap:** first start uses a Keycloak bootstrap administrator username/password supplied only through ignored local `.env`; bind its admin UI to loopback. The operator uses the local Admin Console or a controlled local bootstrap procedure to create one named development user, require password update, then creates/maps that Keycloak subject in Identity Service and explicitly grants the initial application owner role. Do not auto-promote the first arbitrary login, ship a universal password, or commit an admin credential. Remove/rotate bootstrap admin access after setup.
- **Production/bootstrap after local:** use a separately approved out-of-band operator/invitation flow. Never reuse the local realm/admin or grant owner based only on signup order.
- **Identity mapping:** use Keycloak `iss` + immutable `sub` as unique external identity key and a separate application UUID as `user_id`. Profile email is an attribute, not the primary identity key.
- **Linking:** linking a Google identity to an existing account is user-initiated from an authenticated session, requires recent reauthentication and explicit confirmation, then calls Keycloak’s account-link/federated-identity administration path and updates Identity’s mapping. Do not silently merge accounts by matching email; require Keycloak-verified email plus user proof and still make merge explicit. Define conflict/unlink behavior before enabling federation.

### Refresh and logout

- Keep access and refresh tokens in browser memory only; never localStorage, sessionStorage, logs, URLs or analytics. Refresh through Keycloak token endpoint using the rotating refresh token; replace it atomically in memory and discard the previous token. Never request offline tokens for the normal browser client. On reload, if no refresh token remains, restart the authorization redirect and let Keycloak SSO determine whether another login prompt is needed.
- On logout, clear both tokens and app state, then perform OIDC RP-initiated logout through Keycloak’s `end_session_endpoint` using `id_token_hint`, a registered `post_logout_redirect_uri`, and a one-time logout `state`. Keycloak ends its SSO session and invalidates the refresh session. Identity account disable/revoke must also be reflected in Keycloak; already-issued JWT access tokens remain valid until expiration unless services add an explicit current-account check.
- Access-token expiry/refresh rotation policy, session idle/max lifetime, account disable propagation and maximum acceptable stale-token window are policy values to approve before implementation. Treat refresh-token reuse as compromise: revoke the token family/session and require fresh authentication.

### Signing-key rotation

Keycloak is the sole signing-key authority. Backend services use the issuer discovery document and JWKS `kid` values; they do not pin one public key or read private signing material. Rotate through Keycloak supported active/passive key lifecycle: publish the new public key before signing with it, retain the previous public key long enough for maximum access-token lifetime plus clock-skew allowance, and verify resource-server JWKS caches refresh when an unknown `kid` appears. Test normal overlap and emergency compromise response. On compromise, disable the affected key, terminate Keycloak sessions/refresh tokens as appropriate, force reauthentication, and accept that outstanding access JWTs may remain usable until expiry unless a service has an explicit revocation check. Define rotation cadence and emergency operator/runbook ownership before production.
### CSRF and browser boundary

Initiate logout only from an explicit same-origin POST/user action with one-time OIDC logout state; do not expose logout as a CSRF-prone GET operation.

API calls use an explicit bearer `Authorization` header, not ambient cookies, so ordinary API mutations are not automatically CSRF-authenticated. Still require PKCE + state/nonce on login, exact CORS origins, reject unexpected `Origin`/Fetch Metadata on browser mutations where supported, If a future BFF or session cookie is introduced, require CSRF tokens (synchronizer/double-submit with origin checks) for all cookie-authenticated mutations; `SameSite` alone is not the control. Keycloak’s login and logout redirect URIs are exact allow-lists.

### Google federation later

Local realm export omits or disables the Google Identity Provider. Local email/password users and all app tests work without Google credentials. In the later Google milestone, create an OAuth client in the approved Google project, register Keycloak’s exact broker callback URL, request only `openid`, `email`, and `profile` initially, and place the client ID/secret in ignored local environment config or the deployed secret manager. Configure the secret in Keycloak, never in React, Identity POM/source, realm export, or logs. Gmail mailbox scopes are a separate later consent and must not be added to sign-in. Federation remains disabled when Google variables are absent; do not commit real Google secrets.
## 7. API Gateway foundation

- React performs OIDC redirects/token exchange directly with Keycloak discovery endpoints; Gateway does not own or proxy credentials. Route `/api/v1/users/**` and account/profile/lifecycle APIs to Identity, `/api/v1/conversations/**` to Communication, and assistant request routes to Orchestration. Keep internal routes unavailable from browser ingress.
- Validate Keycloak JWTs at edge from configured OIDC `issuer-uri` discovery/JWKS; verify explicit API audience, issuer, signature and expiry. Apply coarse scopes/role checks, then let each owner service independently validate the token and enforce current business authorization and resource ownership. Gateway owns no domain data.
- Strict CORS origins, request/body limits, header allow-list, response timeout and rate limit. Do not log prompts, messages, tokens or personal data.
- Generate/validate bounded `X-Correlation-ID` or standard trace context and return it. Use a common JSON error envelope with stable codes, no stack traces or secret-bearing exception text.
- Do not retry mutations by default. Set connect/response timeouts, circuit breakers and concurrency limits. Fail safe with `503`/`504`. Spring Cloud CircuitBreaker + Resilience4j is reasonable but not in current POM; add only with reliability milestone.
- Keep Gateway WebFlux reactive end-to-end; no MVC dependency or blocking DB calls on event loop. Keep it stateless except bounded in-memory controls.

## 8. Docker Compose local infrastructure

Create infra-only Compose under `infrastructure/docker/`. The M1 implementation pins `pgvector/pgvector:0.8.7-pg17-bookworm`, `rabbitmq:4.4.0-management`, and `quay.io/keycloak/keycloak:26.7.4`. PostgreSQL publishes loopback port 5432 and initializes `personal_assistant` (owner `assistant_migrator`) and `keycloak` (owner `keycloak`) only when its named data volume is empty. The checked-in init script uses Postgres entrypoint first-initialization semantics; changing `.env` later does not recreate roles/passwords. Resetting with `docker compose down -v` destroys local data.

RabbitMQ publishes loopback AMQP 5672 and management UI 15672, with a named data volume and broker ping health check. Keycloak runs `start-dev` only for local use, waits for PostgreSQL health, and publishes browser/admin port 8180 and management health/metrics port 9000 on loopback. Its canonical issuer is `http://localhost:8180/realms/personal-assistant-local`; realm import comes from `infrastructure/docker/keycloak/realm/`. The readiness probe uses Keycloak's management endpoint. Never expose these dev-mode endpoints beyond loopback or use dev mode in deployed environments.

Required credentials are supplied through ignored `.env` copied from `.env.example`; Compose interpolation fails when required values are missing or empty. The example contains variable names and non-secret defaults only. Use unique disposable local passwords. The first app DB owner is a migration-owner placeholder; M2 must introduce per-service schema/migration/runtime credentials before services connect. The realm export has no users, Google provider, bootstrap-admin password, signing key, or client secret. Local startup creates no application user: provision the first local owner through an explicit Keycloak user creation plus Identity profile bootstrap flow defined in M3. Google federation remains disabled and requires no credentials locally.

From the repository root, use `docker compose -f infrastructure/docker/docker-compose.yml up -d`, then `docker compose -f infrastructure/docker/docker-compose.yml ps`. Check Keycloak readiness at `http://localhost:9000/health/ready`, discovery at `http://localhost:8180/realms/personal-assistant-local/.well-known/openid-configuration`, and broker health with `docker compose -f infrastructure/docker/docker-compose.yml exec rabbitmq rabbitmq-diagnostics -q ping`. Use `docker compose ... down` to stop while preserving volumes; `down -v` removes data. Run the containers only on a trusted local machine.
- Optional `observability` profile for OTel Collector, Prometheus, Grafana. Keep base `up` lightweight. A trace store/UI is not selected by existing architecture; see approval decisions.
- Add exporters only if app/platform metrics need them; do not expose database contents/credentials.

Pin supported image tags (prefer digests for CI/reproducibility, never `latest`). Bind to `127.0.0.1`: PostgreSQL 5432, AMQP 5672, Rabbit management 15672, documented metrics/UI ports. Do not expose DB/broker to LAN. Include health checks, volumes and resource guidance. This is not HA production infrastructure.

Commit `.env.example` with variable names and non-secret placeholders. Developers copy to ignored `.env`; Compose fails clearly if required variables are absent. Never commit real credentials. Include placeholders for local Keycloak bootstrap admin credentials and DB credentials; these are disposable dev-only values. Use distinct local service DB users, a Keycloak-only DB role, and RabbitMQ users/vhosts where practical. Production secrets use the already-planned AWS Secrets Manager/IAM/KMS when AWS is in scope, not a new local config server. Run Java services on host via Maven Wrapper for simple debugging.

Keep a realm/client export under `infrastructure/docker/keycloak/realm/` with realm `personal-assistant-local`, public SPA client `personal-assistant-web`, API audience/client scope `assistant-api`, and confidential service client `identity-admin` only if Admin API role projection is used. Allow only exact localhost redirect/logout URIs, require PKCE `S256`, configure short-lived access tokens, refresh rotation and app-role token mapping. Local discovery URL is `http://localhost:8180/realms/personal-assistant-local/.well-known/openid-configuration`; set `KEYCLOAK_ISSUER_URI`, `KEYCLOAK_WEB_CLIENT_ID`, and `KEYCLOAK_API_AUDIENCE` as non-secret values in local env config. Compose Keycloak bootstrap uses `KC_BOOTSTRAP_ADMIN_USERNAME` and `KC_BOOTSTRAP_ADMIN_PASSWORD`; its DB connection uses `KC_DB`, `KC_DB_URL`, `KC_DB_USERNAME` and `KC_DB_PASSWORD`. If Identity needs a confidential Admin API client, pass its secret as `KEYCLOAK_IDENTITY_ADMIN_CLIENT_SECRET`. Import configuration only, not bootstrap admin passwords, user passwords, Google credentials, generated signing private keys or production key material. The SPA is a public client and has no client secret. Any confidential Identity Service Admin API client secret comes only from ignored `.env` locally and a secret manager in deployed environments. Pin import/config format to the chosen Keycloak image version and document that realm edits must be exported/reviewed rather than silently diverging.

## 9. Observability and health

Current services expose only Actuator `health`/`info`, health details hidden. Add liveness/readiness groups and protected Prometheus endpoint after adding registry dependency. Do not expose env/config/beans/mappings/heap dump or arbitrary Actuator endpoints. Readiness reflects dependencies required for useful traffic; liveness should not fail just because DB/Rabbit is temporarily unavailable.

Use Micrometer and OpenTelemetry context propagation. Structured logs include time, service, environment, level, trace/span IDs, correlation ID and error code. Never log Authorization/Cookie headers, secrets, prompts, message/email/document content or raw SQL parameters. Apply retention/access controls.

- **Metrics:** request rate/latency/error, JVM, DB pool, migration outcome, broker publish/consume/retry/DLQ and queue depth. No user IDs/high-cardinality sensitive labels.
- **Traces:** Gateway-to-service propagation and DB/broker spans with sampling and redaction.
- **Dashboards/alerts:** availability, p95/p99, errors, dependency health, queue age/depth and DLQ growth. Set numeric SLOs after baseline.
- **LLM telemetry:** not active yet. Later record provider/model, latency and token counts; exclude prompts/output absent privacy review. Langfuse is in broader architecture but not needed in foundation.

An OTel Collector transports/processes telemetry but is not a durable trace query UI. Pick a trace backend explicitly before claiming end-to-end trace storage.

## 10. Security requirements

- Least privilege across network, broker, DB, service identity and endpoints; default deny. Keycloak admin console/API is loopback-only locally; Identity Service has only the Admin API permissions required for user mapping and controlled app-role projection.
- TLS in deployed environments; local endpoints are loopback only. Rotate credentials/signing keys and document rotation/compromise response.
- Separate Flyway owner/runtime roles. No app superuser. Restrict Rabbit vhost permissions; management UI loopback-only.
- Validate request shape, lengths, MIME and body size; parameterized SQL; output encoding; secure cookie/CORS/CSRF. Add brute-force controls and safe account-enumeration behavior.
- Keycloak owns password hashing/policy and refresh-token storage/rotation; application services never persist these credentials. Secrets are never in source, logs, application DB plaintext or model context.
- Validate OIDC state/nonce/PKCE/redirect, JWT issuer/audience/time/signature, broker event schema and producer identity. Treat external/model output as untrusted. Use HTTPS for deployed Keycloak discovery/JWKS/token endpoints; local HTTP is limited to loopback development.
- Owner service checks every record access, including list/search. Add `user_id` from first schema; no cross-schema SQL/shared credentials.
- Add dependency/SBOM and secret scanning when tool/policy ownership is selected. Do not make an unowned broad scanner a blocker without false-positive handling.
- Audit app account/role lifecycle and authorization denial in Identity/services; Keycloak owns authentication/session audit. Correlate safely without copying tokens, credential values or personal payloads.

## 11. Integration testing strategy

Keep unit suite fast. No test requires Google account, real LLM, or cloud resource.

1. **Unit:** JUnit 5 for validation, authorization, token/session policy, idempotency and retry classification; mock external boundaries.
2. **Service + DB:** Testcontainers PostgreSQL matching the local pgvector/PostgreSQL 17 image. Apply both service Flyway migrations from empty schemas; verify runtime/migrator/Keycloak isolation, grants, constraints/indexes, startup failure, repeated startup, and a fixture migration from a prior version.
3. **Broker:** Testcontainers RabbitMQ for topology, serialization, confirms, ack, duplicates, retry bounds and DLQ. Assert outbox and business write commit atomically.
4. **HTTP/API:** Test Gateway auth/route/error/CORS/timeout and service ownership. MockMvc for MVC, WebTestClient for reactive Gateway. Verify invalid/wrong-audience token, missing scope, cross-user IDs, CSRF, oversized request and stable error.
5. **Contract:** Validate OpenAPI, AsyncAPI/JSON Schema in CI; reject breaking changes under same major. Contract tests only for actual edges.
6. **Compose smoke:** Start PostgreSQL, RabbitMQ and Keycloak; import local realm; wait for dependency health; run migrations; verify OIDC discovery/JWKS and service health; stop cleanly. Separate from fast unit checks.
7. **Failure/security:** DB/broker outage, timeout, circuit open, duplicate/poison event, expired/revoked token, Keycloak outage, wrong issuer/audience, JWKS key rotation, refresh reuse, logout and account disable. Verify no duplicate effect or leakage. Use a Keycloak container with imported local realm config; Google federation stays disabled in tests.

CI runs unit/contract every change and container integration on PRs where Docker is available. Local Compose and Testcontainers versions align. Never require Ollama/OpenAI for correctness tests.

## 12. Implementation sequence and acceptance criteria

| Milestone | Work | Acceptance |
|---|---|---|
| **M0 — Decision gates** | Confirm phase scope, Keycloak session/token policy, bootstrap/role projection, event need and trace backend; name threat-model owner. | Remaining policies are recorded and security-sensitive defaults have owners. Keycloak provider choice is not reopened. |
| **M1 — Local dependencies and realm** | Compose for PostgreSQL/pgvector, RabbitMQ and Keycloak; health, volumes, loopback ports, separate Keycloak DB role, `.env.example`, versioned local realm/client import. | Clean setup starts all three; Keycloak discovery/JWKS work at canonical issuer; realm imports with public PKCE client; missing env fails clearly; restart preserves data; no secret committed. |
| **M2 — Ownership/migrations** | Add service migration/runtime roles and `identity` / `communication` schemas to the existing `personal_assistant` database; configure Flyway and initial migrations; add Testcontainers permission and migration tests. | Each schema migrates with its owner credential; runtime DML works but DDL and cross-schema/Keycloak access fail; migration failure blocks startup; repeat startup does not reapply; upgrade fixture passes; no cross-schema FK; no second app database. |
| **M3 — Identity boundary** | Integrate Identity with Keycloak subject mapping, application profiles/lifecycle, app-role ownership/projection, controlled bootstrap and least-privileged Admin API client. | Keycloak owns credential/session/token operations; Identity owns profile/lifecycle/roles; first owner is explicitly provisioned; role projection/reconciliation is observable; no auto-promotion or credential leakage. |
| **M4 — Gateway/protected API** | Configure Gateway and each resource server for Keycloak discovery/JWKS, audience and scope validation; add routes, CORS/CSRF, limits, correlation, errors, timeouts/circuit policy. | Missing/invalid/wrong-audience/expired JWTs fail closed at Gateway and service; owners recheck roles and ownership; JWKS rotation works; outage behavior is safe. |
| **M5 — Messaging reliability** | Topology and only justified first event, contracts, outbox/inbox where used, bounded retry/DLQ runbook. | Contract passes; duplicate does not duplicate state; bounded recovery; poison event isolated. If no consumer exists, defer outbox tables. |
| **M6 — Telemetry** | Health groups, Prometheus metrics, trace propagation/collector, dashboards/redaction; approved trace backend if selected. | Correct readiness/liveness; protected scrape; request correlated across services; no sensitive telemetry; dependency/DLQ visible. |
| **M7 — Integration hardening** | Testcontainers, API/contract/security/failure tests, Compose smoke and migration/backup/replay/key-rotation runbooks. | CI covers migration/broker failures; clean setup reproducible; restore/replay exercised; tests require no provider secrets. |

## 13. Risks and trade-offs

| Risk / trade-off | Mitigation |
|---|---|
| One PostgreSQL server is shared failure/resource domain | Accept initially for local/single-user simplicity; schema isolation protects ownership, not availability. Split only for measured need. |
| Shared server tempts cross-service joins | Separate creds/migrations, prohibit cross-schema access/FKs, use APIs/events. |
| Keycloak is an auth dependency and compromise boundary | Keep it private, patch/pin versions, restrict admin access, back up its own DB and define recovery. Services validate locally from cached JWKS so brief outage does not interrupt already-valid tokens. |
| Broker adds operations before consumers exist | Start agreed broker, create queues/outboxes only for real async use. |
| Outbox/inbox increase complexity | Apply only where event must be atomic with local state; use REST for immediate flows. |
| Retry can duplicate side effects | Idempotency, inbox uniqueness, bounded retries, reconciliation for uncertain outcomes. |
| Gateway becomes policy bottleneck/SPOF | Stateless Gateway; owner services authorize; define timeout/failure behavior; scale based on deployment need. |
| Event payloads leak PII | Minimum identifiers/state, schema review, authorized API lookup, telemetry redaction. |
| Local config leaks secrets | Ignored `.env`, placeholders only, loopback ports, CI secret store. |
| Scope expands into full product architecture | Defer Temporal, new domain services, vector retrieval, Kubernetes, Redis and cloud deploy absent concrete approved need. |
| Observability adds memory/maintenance cost | Optional Compose profile; defer Langfuse/trace UI until approved workflow need. |
| `user_id` is mistaken for tenant isolation | Include ownership keys and tests now; claim isolation only after auth/deletion/isolation tests pass. |

## 14. Repository inconsistencies and human decisions

### Inconsistencies observed

- Roadmap calls Phase 1 **“Identity and chat foundation”**, while this request calls it **“Core Platform Foundation”** and emphasizes infrastructure. Confirm whether chat persistence/UI remains in phase. This update resolves the scope in favor of the minimal sign-in and conversation/chat vertical slice in Phase 1.
- Consolidated architecture describes Career, Memory, Governance, Notification, Document Intelligence and Integration capabilities/schemas. Repository has five Phase 0 modules; Phase 0 docs explicitly say not to create empty future services. This spec reserves future ownership only.
- Existing API docs contain proposed Gmail/document/career/governance/notification/workflow APIs and events. They are not implemented APIs; Phase 1 must not imply otherwise.
- Identity and Communication POMs now include JDBC, PostgreSQL JDBC, Flyway core/PostgreSQL support and Testcontainers PostgreSQL/JUnit. Other modules still do not include database/auth/broker/metrics instrumentation dependencies; M2 does not add any to them.
- Current service config still exposes only Actuator health/info. Gateway has no routes/auth. M1 Compose and M2 Identity/Communication schema/migrations exist; no broker topology, frontend app or application APIs are implemented.
- LLM Gateway has OpenAI/Ollama dependencies but model categories are configured `none`; no provider calls exist. Preserve disabled default until model milestone.
- README describes React/future infrastructure but says frontend is not implemented. Empty contracts/infrastructure folders are placeholders.

### Human approval required

Keycloak as the local OIDC provider is approved and treated as an architecture decision here. The following security and operating details remain open:

1. **First-user/bootstrap:** who provisions the local owner; what is the production out-of-band bootstrap/invitation flow; which application role is initial owner; what does account disable propagation guarantee?
2. **Role projection:** confirm Identity DB as role authority and Keycloak client-role claims as projection; define pending/reconciliation handling and acceptable revocation delay.
3. **Account linking:** approve recent reauthentication/confirmation and conflict/unlink rules. Automatic merge by email is prohibited in this proposal.
4. **OIDC client/token policy:** approve client IDs, exact redirect origins, API audience, access-token TTL, refresh rotation/reuse policy, Keycloak SSO idle/max lifetimes and maximum stale-role/account window.
5. **Logout/CSRF:** confirm RP-initiated logout UX and whether a BFF/cookie session will ever be introduced. If so, require CSRF tokens for cookie-authenticated state changes.
6. **Google federation:** name Google Cloud project owner, callback URI, minimal scopes and secret rotation owner before the later integration. Local development remains independent of Google.
7. **Keycloak operations:** choose production hosting/database, TLS/hostname, backup/recovery, admin access, patch cadence and signing-key rotation cadence. Local `start-dev` is not production topology.
8. **DB isolation:** M1/M2 establish one PostgreSQL server with one application database, service-owned schemas/roles, and a separate Keycloak database. Decide when workload or isolation needs justify a managed or separately deployed database.
9. **Messaging:** first event, envelope/version, idempotency retention, retry/DLQ limits, replay owner and whether any Phase 1 write needs an outbox.
10. **Central configuration:** this spec recommends environment-based config and no Spring Cloud Config Server. If a runtime central config service is required, approve its operator, availability, encryption and bootstrap.
11. **Tracing and operations:** select trace storage/query backend; approve audit/DLQ retention, backup RPO/RTO, and numeric SLO/alert targets.

## 15. Summary and first implementation task

Sequence: M1 local PostgreSQL/pgvector, RabbitMQ and Keycloak Compose artifacts are prepared; M2 service-owned schemas and Flyway are implemented, with actual container tests pending Docker Engine; next resolve remaining security policies, integrate Identity profiles/roles with Keycloak, configure Gateway and backend JWT validation, deliver the approved sign-in/chat slice, add only necessary versioned events, add health/metrics/traces, and finish with integration, failure and security tests.

**Next implementation task (M3):** integrate Identity profile/account lifecycle and role authority with Keycloak subject mapping and the previously documented controlled bootstrap/linking policy. Before M3 authentication integration, resolve first-user bootstrap, role projection/revocation window, account linking, OIDC client/audience/token lifetimes, logout/CSRF and Keycloak operations. M2 container-backed database permission and migration acceptance remains pending Docker Engine availability.
