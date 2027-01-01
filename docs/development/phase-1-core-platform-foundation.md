# Phase 1 — Core Platform Foundation

**Status:** M1 infrastructure, M2 database ownership/Flyway, M3 Identity Service, M4 Gateway/resource-server authentication, M4.1 hardening and the M5 reusable RabbitMQ foundation are implemented. M6 telemetry is implemented on `feat/m6-observability-telemetry`.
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
    Communication -->|current account / role check, max 30 s cache| Identity
    Orchestration -->|current account / role check, max 30 s cache| Identity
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
    Apps[Five services] -. protected metrics .-> Prom[Prometheus]
    Apps -. OTLP traces .-> OTel[OpenTelemetry Collector / nop exporter]
    OTel -. accepted then discarded .-> Trace[No trace storage selected]
    MQ -. broker metrics .-> Prom
    Prom --> Grafana[Grafana dashboards]
```

Keycloak owns authentication credentials, password policy, login sessions, token issuance, signing keys and Google identity federation. Identity Service owns application profiles, account lifecycle and application-specific role policy/assignments. Keycloak’s role claims, when used, are a projection of Identity-managed assignments, not a separate role-administration surface. Compose runs Keycloak locally alongside PostgreSQL and RabbitMQ; developers can run Java services from Maven Wrapper. No real Google credentials are needed for local sign-in.

## 2. Component responsibilities

| Component | Phase 1 responsibility | Boundary |
|---|---|---|
| Keycloak | OIDC provider, local credentials/password policies/sessions, token issuance/signing/JWKS, realm and client configuration, Google federation when enabled | Owns authentication secrets and sessions; app services never administer credentials. |
| API Gateway | Browser routes, Keycloak OIDC/JWT validation, request limits, CORS/CSRF boundary, correlation, edge errors, routing | No business tables/provider secrets; owners repeat authorization. |
| Identity Service | Application user profiles, account lifecycle, application-specific role assignments, Keycloak subject mapping, current authorization response, controlled role-claim projection and reconciliation | Does not own passwords, login sessions, refresh tokens, signing keys or Google federation. |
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
| Identity Service | `identity` | M2: `user_profile` (stable UUID, unique Keycloak issuer+subject, optional email/display name, lifecycle status); `app_role`; `user_role_assignment`. M3: `keycloak_projection_outbox` (durable pending/retry work) and `identity_audit_event` (operator/profile/lifecycle/role actions and approval reference). | `identity_migrator` owns schema and DDL; `identity_runtime` has DML and sequence-use only in this schema. No credentials, sessions or tokens. |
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

M4 implements Gateway JWT validation and explicit local routes for Identity, Communication (`/api/v1/conversations/**` and `/api/v1/messages/**`), AI Orchestration and LLM Gateway. The Gateway and all backend resource servers validate issuer, signature, expiry/time claims and `assistant-api` audience from Keycloak OIDC discovery/JWKS. Services remain inaccessible without a valid bearer token even when called directly, except the exact Identity owner-bootstrap POST, which is protected by Identity's separate bootstrap token. The Gateway removes caller-provided `X-User-Id`, `X-User-Roles` and `X-Authenticated-User` headers. Only actuator health is public. The Gateway allows one configured browser origin, disables cookie credentials, replaces caller-supplied request IDs with a generated correlation ID, and applies bounded connect/response timeouts without automatic retries. No Redis rate limiter or circuit-breaker dependency is added while the routed services have no product API contracts; upstream timeout and connection errors fail closed and surface as gateway errors. When service APIs are introduced, those services must own role checks and resource ownership and use Identity’s authoritative authorization response with a maximum one-minute privileged-role cache, five-minute ordinary-role cache and 30-second account-status cache.

Identity’s application-role assignment store is authoritative. Keycloak client-role claims are a projection managed only by Identity Service through a dedicated confidential Admin API client. Database changes and projection work are committed together; projection failures stay pending with bounded exponential retry and periodic reconciliation. The service account is limited to user/client query and view plus user management permissions and receives no realm/client administration rights. Identity authorization endpoints read current database status and roles. Protected services must query this trusted endpoint and cache the result for at most 30 seconds; invalidation may shorten that window when an event path is available. Sensitive operations fail closed if current status cannot be checked. Ordinary role claim staleness is at most five minutes; OWNER/ADMIN revocation staleness is at most one minute. Account disablement uses the stricter 30-second check regardless of access-token lifetime.

### OIDC request flow

1. React is registered as a **public OIDC client**; it has no client secret. The browser starts Authorization Code flow with PKCE `S256`, random `state`/`nonce`, and strict redirect allow-lists against Keycloak’s `authorization_endpoint`.
2. Keycloak authenticates a local user (with its own password policy) or, when configured later, federates to Google. Keycloak returns an authorization code. The browser exchanges it using the PKCE verifier at Keycloak’s token endpoint.
3. The browser sends the access token as `Authorization: Bearer` to Gateway. Configure a dedicated API audience/client scope so `aud` explicitly names this API; never accept a token issued for an unrelated client.
4. Gateway and each backend resource server load issuer metadata from the configured Keycloak discovery URL, validate JWT signature from JWKS, exact `iss`, `aud`, time claims and required scopes/roles. The JWT `sub` is the stable Keycloak subject; Identity maps `(iss, sub)` to application user UUID. No request trusts a caller-supplied user ID/header as identity.
5. Identity returns profile/account status and maintains app roles. Gateway applies coarse edge authorization; the owner service checks current account/role authorization through Identity with a cache no longer than 30 seconds and then checks resource ownership. For sensitive OWNER/ADMIN operations, a failed current authorization lookup fails closed. Projected token roles are not current status authority.

### User bootstrap and account linking

- **Local bootstrap:** an operator creates a named Keycloak user in the local Admin Console, requires a password update, then calls Identity’s one-time bootstrap endpoint with that exact Keycloak subject and a separate bootstrap token supplied only through ignored local environment configuration. Identity verifies that the Keycloak user exists and is enabled, creates/maps the profile, and explicitly grants OWNER. The endpoint refuses further bootstrap after an active OWNER exists. Do not automatically grant USER/OWNER/ADMIN on first login; do not commit either bootstrap credential.
- **Production/bootstrap after local:** use a controlled, audited, out-of-band operator procedure. An authorized operator must explicitly approve every additional OWNER assignment and supply an approval reference that Identity records. Maintain an emergency recovery procedure: authorized operator issues a short-lived bootstrap credential, uses the one-time endpoint when no active OWNER remains, verifies access, and revokes the credential. Never reuse local admin/bootstrap credentials.
- **Identity mapping:** use Keycloak `iss` + immutable `sub` as unique external identity key and a separate application UUID as `user_id`. Profile email is an attribute, not the primary identity key.
- **Account status:** Identity’s database is authoritative. Disabled/deleted users receive no effective application roles; Identity reports status directly even while their previously issued access token is still valid. Other services check `/api/v1/identity/me/authorization` and cache for no more than 30 seconds. On lookup failure, sensitive operations fail closed. Keycloak disablement and role removal are projected asynchronously and reconciled; the Identity status check is the immediate application access control.
- **Linking:** account linking is deferred in M3. Resolve only exact `(issuer, subject)` mappings. Never merge by email. Any future account linking requires a separate security review and explicit confirmation, conflict and unlink rules.

### Identity Service M3 API and authorization boundary

- `GET /api/v1/identity/me` returns the provisioned active application profile for the validated token subject. First login never inserts a profile. An unprovisioned identity receives `IDENTITY_NOT_PROVISIONED` until an authorized operator provisions it.
- `GET /api/v1/identity/me/authorization` returns the current database status and role set for that exact token subject. A disabled/deleted subject receives its current inactive status and no effective roles, even when its Keycloak access token has not expired. Backend owners call this endpoint with the user’s validated bearer token and cache no more than 30 seconds. Sensitive requests fail closed when the check times out or is unavailable. A later approved event path can invalidate caches sooner.
- `PATCH /api/v1/identity/me` updates application-owned profile fields. `POST /api/v1/identity/users`, `PATCH /api/v1/identity/users/{userId}/status`, and role grant/revoke endpoints require an active OWNER verified against the Identity database, not a possibly stale token role. OWNER/ADMIN grants require an approval reference written to the audit table; revocation does not require an approval reference. The last active OWNER cannot be disabled, deleted or revoked through the normal API.
- `POST /api/v1/identity/bootstrap/owner` is the only no-bearer endpoint. It requires a separate high-entropy `X-Identity-Bootstrap-Token`, refuses to run while an active OWNER exists, serializes concurrent first-owner attempts, and verifies the subject is an enabled Keycloak user through the Admin API. The token and admin-client secret are never logged or returned. Leave the endpoint disabled when no bootstrap token is configured.
- The `assistant-api` Keycloak client owns USER/OWNER/ADMIN client roles and the public `personal-assistant-web` client receives the `assistant-api` audience. The confidential `identity-admin` service account is server-side only and has only user/client query/view and user-management Admin API permissions; it has no realm or client administration roles. Identity stores DB state plus outbox atomically, performs idempotent Keycloak projection, retries with capped exponential backoff, and reconciles desired account/role state every minute. A projection-status view is OWNER-only.
- Account status is immediately authoritative in Identity. Keycloak user disablement and removal of projected roles are asynchronous effects. M4 resource servers must honor the current Identity status check with a maximum 30-second cache; role claims alone cannot authorize sensitive operations. No RabbitMQ account event/invalidation is introduced in M3 because no consumer topology exists yet.

### Refresh and logout

- Keep access and refresh tokens in browser memory only; never localStorage, sessionStorage, logs, URLs or analytics. Refresh through Keycloak token endpoint using the rotating refresh token; replace it atomically in memory and discard the previous token. Reuse of an invalidated refresh token must be tested to revoke the intended token family/session. Never request offline tokens for the normal browser client. On reload, if no refresh token remains, restart the authorization redirect and let Keycloak SSO determine whether another login prompt is needed. Local realm policy is 5-minute access tokens, rotation enabled, reuse 0, SSO idle 30 minutes / max 12 hours, and client idle 30 minutes / max 12 hours.
- On logout, clear both tokens and app state, then perform OIDC RP-initiated logout through Keycloak’s `end_session_endpoint` using `id_token_hint`, a registered `post_logout_redirect_uri`, and a one-time logout `state`. Keycloak ends its SSO session and invalidates the refresh session. Identity account disable/revoke must also be reflected in Keycloak; already-issued JWT access tokens remain valid until expiration unless services add an explicit current-account check.
- Treat refresh-token reuse as compromise: revoke the token family/session and require fresh authentication. The approved initial role windows are five minutes for ordinary changes and one minute for OWNER/ADMIN revocations. Account disablement takes effect through current status checks with a 30-second maximum cache window.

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

RabbitMQ publishes loopback AMQP 5672, management UI 15672 and Prometheus metrics 15692, with a named data volume, broker ping health check and the Prometheus plugin enabled via the versioned `enabled_plugins` file. Keycloak runs `start-dev` only for local use, waits for PostgreSQL health, and publishes browser/admin port 8180 and management health/metrics port 9000 on loopback. Its canonical issuer is `http://localhost:8180/realms/personal-assistant-local`; realm import comes from `infrastructure/docker/keycloak/realm/`. The readiness probe uses Keycloak's management endpoint. Never expose these dev-mode endpoints beyond loopback or use dev mode in deployed environments.

Required credentials are supplied through ignored `.env` copied from `.env.example`; Compose interpolation fails when required values are missing or empty. The example contains variable names and non-secret placeholders only. Use unique disposable local passwords. The realm export contains no human users, Google provider, bootstrap-admin password, or signing key. It contains an environment placeholder for the confidential Identity Admin client secret. Local startup creates no application user: an operator provisions the first owner using the M3 bootstrap procedure. Google federation remains disabled and requires no credentials locally.

From the repository root, use `docker compose -f infrastructure/docker/docker-compose.yml up -d`, then `docker compose -f infrastructure/docker/docker-compose.yml ps`. Check Keycloak readiness at `http://localhost:9000/health/ready`, discovery at `http://localhost:8180/realms/personal-assistant-local/.well-known/openid-configuration`, and broker health with `docker compose -f infrastructure/docker/docker-compose.yml exec rabbitmq rabbitmq-diagnostics -q ping`. Use `docker compose ... down` to stop while preserving volumes; `down -v` removes data. Run the containers only on a trusted local machine.
- Optional `observability` profile for Prometheus, Grafana and the OTLP Collector. Keep base `up` lightweight. The Collector discards spans until the trace storage/UI decision is approved.
- Add exporters only if app/platform metrics need them; do not expose database contents/credentials.

Pin supported image tags (prefer digests for CI/reproducibility, never `latest`). Bind to `127.0.0.1`: PostgreSQL 5432, AMQP 5672, Rabbit management 15672, documented metrics/UI ports. Do not expose DB/broker to LAN. Include health checks, volumes and resource guidance. This is not HA production infrastructure.

Commit `.env.example` with variable names and non-secret placeholders. Developers copy to ignored `.env`; Compose fails clearly if required variables are absent. Never commit real credentials. Include placeholders for local Keycloak bootstrap admin credentials and DB credentials; these are disposable dev-only values. Use distinct local service DB users, a Keycloak-only DB role, and RabbitMQ users/vhosts where practical. Production secrets use the already-planned AWS Secrets Manager/IAM/KMS when AWS is in scope, not a new local config server. Run Java services on host via Maven Wrapper for simple debugging.

The realm export contains public SPA client `personal-assistant-web`, bearer-only API-role client `assistant-api`, and confidential service client `identity-admin`. It sets Authorization Code + PKCE S256, exact localhost redirects, API audience `assistant-api`, 5-minute access tokens, refresh rotation/reuse 0, SSO idle/max 30 minutes/12 hours, and client idle/max 30 minutes/12 hours. The `identity-admin` service account receives only the reviewed `realm-management` roles needed to query/view users and clients and manage user role mappings/account enabled state. Its secret is an environment placeholder `IDENTITY_ADMIN_CLIENT_SECRET`; Compose sources it from `KEYCLOAK_IDENTITY_ADMIN_CLIENT_SECRET`. The browser client has no secret. The Identity host process also receives `KEYCLOAK_IDENTITY_ADMIN_CLIENT_SECRET`, `KEYCLOAK_ISSUER_URI`, and `KEYCLOAK_API_AUDIENCE`; the bootstrap token is a separate `IDENTITY_BOOTSTRAP_TOKEN` and is not used by Keycloak. Keep every real value in ignored `.env` or a managed secret store. Keycloak resolves environment placeholders in realm imports; verify the imported client has a non-empty secret without printing it. On an existing Keycloak realm, startup import does not silently update the persisted realm; apply reviewed changes in the Admin Console or recreate only the disposable local Keycloak realm/volume after backing up any needed local state.

## 9. Observability and health

Each service exposes Actuator `health`, `info`, and bearer-protected `prometheus`. Health details stay hidden. Liveness/readiness paths are enabled. Identity and Communication readiness include PostgreSQL; Communication and AI Orchestration readiness include RabbitMQ. Gateway, Orchestration and LLM readiness otherwise reflect application readiness, while liveness does not fail solely because DB/Rabbit is unavailable. Do not expose env/config/beans/mappings/heap dump or arbitrary Actuator endpoints.

Use Micrometer Prometheus registry and Spring Boot OpenTelemetry with W3C trace-context propagation. The optional Compose `observability` profile runs Prometheus, Grafana and the OpenTelemetry Collector; service scrape uses a dedicated confidential Keycloak client-credentials client projected into the `assistant-api` audience. OTLP span export is disabled by default and can be enabled with `TRACING_EXPORT_ENABLED=true` when the Collector is running. Its `nop` exporter accepts and discards spans, keeping durable trace storage undecided and avoiding an implicit Jaeger/Tempo choice. The Collector's Compose health check probes its health extension. OTLP metric export is disabled because metrics use Prometheus scraping. RabbitMQ's Prometheus plugin exposes broker/queue metrics on its local metrics port. A provisioned dashboard covers request volume, 5xx rate, p95 latency, JVM heap, Hikari active connections, ready queue depth and unacknowledged messages. HTTP latency histogram buckets are enabled. Keep metric labels bounded; never label by user, request, conversation, message or trace ID.

Service logs use ECS JSON on console and include application name and trace/span correlation IDs through MDC. A shared `StructuredLoggingJsonMembersCustomizer` redacts common credential assignments, bearer tokens, JWTs, email addresses and sensitive fields such as password/authorization before JSON is written. Tests cover those redaction cases. This cannot reliably identify arbitrary prompts or request bodies: never pass those values to a logger. Apply retention/access controls. Liveness/readiness health responses expose no component detail. Prometheus, Grafana and OTLP receiver ports bind to loopback in local Compose; Prometheus service scrapes authenticate with OAuth2 client credentials and no secret is committed.

- **Metrics:** request rate/latency/error, JVM, DB pool, migration outcome, broker publish/consume/retry/DLQ and queue depth. No user IDs/high-cardinality sensitive labels.
- **Traces:** Gateway-to-service propagation and DB/broker spans with sampling and redaction.
- **Dashboards/alerts:** availability, p95/p99, errors, dependency health, queue age/depth and DLQ growth. Set numeric SLOs after baseline.
- **LLM telemetry:** not active yet. Later record provider/model, latency and token counts; exclude prompts/output absent privacy review. Langfuse is in broader architecture but not needed in foundation.

Trace context propagates through instrumented HTTP and RabbitMQ edges and is available in correlated logs. Gateway tests verify HTTP propagation; the RabbitMQ Testcontainers test verifies W3C trace-context headers survive a broker round trip. OTLP spans reach the local Collector only when `TRACING_EXPORT_ENABLED=true` and the optional profile runs; the no-op exporter discards them. There is no trace database or trace UI. Selecting a durable backend/query UI and production retention/access policy remains an open human decision. Sampling is environment-configurable and defaults to 100% for local diagnostics; production sampling must be set deliberately after load/cost review.

## 9.1 Messaging foundation (M5)

RabbitMQ is already present in local Compose with durable storage, a health check, loopback-only ports, a dedicated vhost and credentials from ignored `.env`. The `messaging-support` Maven module provides the reusable AMQP 0.9 connection support, durable topic exchanges (`assistant.events.v1` and `assistant.events.dlx.v1`), durable dead-letter queue (`assistant.events.dead-letter.q`), event envelope, publisher confirm/return handling, bounded listener retry and an idempotent-dispatch SPI. The JSON Schema is `contracts/events/event-envelope.schema.json`; event types use lower-case dotted names and `schemaVersion` is a major/minor string.

There is deliberately no business event binding, producer, consumer, outbox or inbox in M5. Consumer services must implement `EventIdempotencyStore` so their durable idempotency marker and business effect commit atomically in their own database transaction. The reusable dispatcher alone cannot provide exactly-once side effects. Use Spring Rabbit publisher confirms (`correlated`), mandatory publishing/returns, and treat a negative confirm, return or timeout as a failed publish. Listener handling makes four total attempts with bounded exponential delay, then republishes to the durable DLX/parking queue and rejects without requeue. The publisher does not silently treat broker failures as success.

When a real transactional producer/consumer flow is approved, add only its service-owned queue and binding, implement the idempotency-store adapter, and introduce that producer's outbox and consumer's inbox only if required to atomically connect local database changes to message delivery. The first proposed later flow is `ConversationCreated` from Communication to AI Orchestration after both APIs and their business effect are defined. Account status remains authoritative in Identity and is not replaced by an asynchronous event.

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
| **M3 — Identity boundary** | Implement JWT validation (issuer/signature/time/audience), stable subject-to-UUID mapping, profile/lifecycle/role APIs, controlled first-owner bootstrap, least-privileged Keycloak Admin API client, durable projection retry/reconciliation and audited privileged changes. | Wrong issuer/audience, bad signature, expired JWT and missing token fail closed; exact `(issuer, subject)` is unique; first login never creates/provisions/promotes; disabled status is returned immediately and protected-service cache contract is ≤30 s; OWNER/ADMIN grants require approval references; other service role caches must remain ≤5 min for ordinary roles and ≤1 min for privileged revocations, using Identity as authority; projection failures remain retryable and drift is reconciled; no credentials or token material are stored/logged. |
| **M4 — Gateway/protected API** | Configure Gateway and each resource server for Keycloak discovery/JWKS and audience validation; add explicit routes, restrictive CORS, bearer-only CSRF policy, correlation IDs and connection/response timeouts. Avoid retries for writes and do not add a rate-limit store without an approved dependency. | Missing/invalid/wrong-audience/expired JWTs fail closed at Gateway and service; health remains public; browser origin is allow-listed without cookie credentials; owner services consult current Identity authorization and enforce ownership; JWKS rotation works; downstream outages fail closed within configured timeout bounds. |
| **M5 — Messaging reliability** | Add reusable RabbitMQ connection/configuration, durable shared exchange/DLX/parking queue topology, event envelope/schema, publisher confirms and returns, bounded listener retry, idempotent-dispatch SPI and broker integration tests. Defer business event and service queue until a real flow exists. | Broker topology redeclares durably; confirmed/routed publishing succeeds; unroutable/nack/timeout fails visibly; consumer failure retries within the configured bound and reaches DLQ; duplicate event IDs are dispatched once through a durable store contract; envelope follows JSON Schema; no event-specific outbox/inbox or business event is invented. |
| **M6 — Telemetry** | Health groups, Prometheus metrics and protected scrape, W3C propagation and OTLP export through local Collector, structured/redacted logs, optional local Prometheus/Grafana/Collector profile, RabbitMQ metrics and dashboard. Do not select a trace backend. | Liveness/readiness reflect configured dependencies; metrics require authenticated scrape; trace context reaches the Collector and spans are discarded by `nop`; structured logs correlate trace/span and redact common credential/PII patterns; tests cover health, scrape security, propagation and redaction; dashboards show service and RabbitMQ signals. |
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
- Identity and Communication POMs now include JDBC, PostgreSQL JDBC, the Spring Boot Flyway starter with PostgreSQL support, and Testcontainers PostgreSQL/JUnit. Other modules still do not include database/auth/broker/metrics instrumentation dependencies; M2 does not add any to them.
- Current service config still exposes only Actuator health/info. Gateway has no routes/auth. M1 Compose and M2 Identity/Communication schema/migrations exist; no broker topology, frontend app or application APIs are implemented.
- LLM Gateway has OpenAI/Ollama dependencies but model categories are configured `none`; no provider calls exist. Preserve disabled default until model milestone.
- README describes React/future infrastructure but says frontend is not implemented. Empty contracts/infrastructure folders are placeholders.

### Human approval required

Keycloak as local OIDC provider and the M3 security decisions below are approved. They are the baseline for implementation:

- Local first user is operator-provisioned and explicitly granted OWNER; never auto-grant OWNER/ADMIN. Production bootstrap is controlled/audited, every additional OWNER requires explicit approval, and an emergency recovery procedure is documented.
- Identity DB is authoritative for account status and app roles. Keycloak is an asynchronous role/account projection with retry and reconciliation. Status cache maximum is 30 seconds; ordinary role maximum is five minutes; OWNER/ADMIN revocation maximum is one minute. Sensitive checks fail closed.
- M3 does not link accounts and maps only exact `(issuer, subject)`; email is not identity equivalence.
- Public web client + Authorization Code/PKCE S256; API audience `assistant-api`; access token 5 minutes; rotating refresh tokens and reuse 0; SSO idle/max 30 minutes/12 hours; client idle/max 30 minutes/12 hours.
- A dedicated confidential server-side Identity Admin client gets only user/client query/view and user-management permissions. Secrets stay in protected environment/managed secret store. RP-initiated logout is used; no BFF or app cookie session is in M3.

The following non-M3 decisions remain open:

1. **Google federation:** name Google Cloud project owner, callback URI, minimal scopes and secret rotation owner before the later integration. Local development remains independent of Google.
2. **Keycloak production operations:** choose production hosting/database, TLS/hostname, backup/recovery, privileged admin access, patch cadence and signing-key rotation cadence. Local `start-dev` is not production topology.
3. **DB isolation:** decide when workload or isolation needs justify a managed or separately deployed database.
4. **Messaging:** first event, envelope/version, idempotency retention, retry/DLQ limits, replay owner and whether any Phase 1 write needs an outbox.
5. **Central configuration:** this spec recommends environment-based config and no Spring Cloud Config Server. If a runtime central config service is required, approve its operator, availability, encryption and bootstrap.
6. **Tracing and operations:** select a durable trace storage/query backend and production retention/access policy; approve audit retention, backup RPO/RTO, and numeric SLO/alert targets. M6 fixes the local OTLP Collector topology but intentionally discards spans until the backend decision.

## 15. Summary and first implementation task

Sequence: M1 infrastructure/realm and M2 database ownership/Flyway are implemented and Docker-verified. M3 delivers Identity JWT validation, controlled profile/bootstrap/lifecycle/role APIs and Keycloak projection/reconciliation. M4 then configures Gateway and downstream services to validate JWTs and enforce the 30-second current-account check and resource ownership before the approved sign-in/chat slice.

**M3 implementation note:** account-linking, Google federation, production Keycloak operations, trace storage and numeric SLO decisions remain deferred; none is required to run the local Identity boundary.

## M7 implementation status (integration hardening)

M7 work is recorded as **in progress; Phase 1 is not accepted yet** while real-consumer recovery and business-message replay remain unproven. The M7 Java 21 CI run passed, and a disposable local database archive round trip is recorded below.

| Area | Implemented / automated | Evidence and limit |
|---|---|---|
| PostgreSQL | Existing pinned PostgreSQL/pgvector Testcontainers suites plus explicit database-unavailable startup tests for Identity and Communication. | Migration owners/runtime separation, denied DDL/cross-schema/Keycloak access, clean/repeat/upgrade/failure paths and schema constraints are exercised by integration suites. Connection loss after successful startup is not covered. |
| Identity/Gateway | Malformed JWT and new-`kid` JWKS refresh tests; Gateway timeout/no-write-retry, malformed bearer/cookie-only, sanitized headers and correlation propagation. | Existing decoder fixture covers issuer, audience, expiry and signature. Gateway uses a controlled decoder fixture. No Communication resource HTTP API exists, so cross-user resource access and owner-service authorization cannot honestly be exercised in this milestone without adding product APIs. |
| RabbitMQ/contracts | Envelope schema validation, forward-compatible optional fields, negative confirm/timeout/connection-failure tests; existing broker integration covers durable topology, returns, retries, DLX and trace headers. | No business producer/consumer exists. Durable idempotency under a real consumer transaction, post-processing acknowledgement, broker-outage recovery of business state, and business replay remain unproven and deferred. |
| Local reproducibility | `infrastructure/docker/smoke-test.ps1` validates Compose config/loopback binds, database separation, RabbitMQ management, OIDC discovery/JWKS, with optional service readiness and observability checks. | Base and optional observability profile smoke runs passed in isolated Compose projects with generated disposable credentials; both removed their containers, networks and volumes. Service-process readiness was not included. Maven Testcontainers tests validate migrations; the smoke script does not drop/reset volumes. |
| Recovery operations | Backup/restore, DLQ inspection/replay controls, Keycloak signing-key rotation/recovery and troubleshooting runbooks added under `docs/operations/`. | A disposable local `pg_dump -Fc` / `pg_restore --exit-on-error` round trip restored probe data into fresh application and Keycloak databases. See the evidence and limits in `docs/operations/backup-and-restore.md`. A service-level restore and production DR are not claimed. Replay remains blocked until a real consumer and reviewed operator workflow exist. |
| CI | Existing workflow runs the full Maven reactor on Java 21; contract and integration tests are part of `clean verify`. | M7 commit `a550ed8` passed GitHub Actions run 14. Local `mvnw.cmd clean verify` passed across all nine reactor projects; the installed runtime was Java 25 with Maven compiler release 21. No external provider credentials are required. |

The remaining human decisions include production Keycloak key management/rotation and emergency recovery, backup encryption/storage/retention plus RPO/RTO, production RabbitMQ durability and replay approval/audit rules, and ownership authorization tests after resource APIs exist. Do not mark M7 complete on compilation alone.
