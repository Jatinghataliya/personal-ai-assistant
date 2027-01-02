# M10 — AI-Powered Conversations

## Request flow

```mermaid
sequenceDiagram
    actor User
    participant Web as React web app
    participant Gateway as API Gateway
    participant AI as AI Orchestration
    participant Comm as Communication Service
    participant LLM as LLM Gateway
    participant Provider as Ollama or OpenAI
    User->>Web: Submit message + Idempotency-Key
    Web->>Gateway: POST /api/v1/ai/conversations/{id}/messages (user JWT)
    Gateway->>AI: Forward authenticated request
    AI->>Comm: Reserve turn (service JWT + user JWT, owner check, persist USER)
    AI->>Comm: Claim turn (service token)
    AI->>Comm: Read up to 20 recent messages (user JWT, owner check)
    AI->>LLM: System instruction + history (service token)
    LLM->>Provider: Spring AI invocation
    Provider-->>LLM: Generated content and optional usage
    LLM-->>AI: Normalized completion
    AI->>Comm: Persist ASSISTANT (service token + claim)
    AI-->>Web: Persisted user and assistant messages
```

The browser token is sent only to Communication Service for active-identity and conversation-ownership checks. Turn reservation/context helpers require both an authenticated Orchestration client and the user bearer token; a browser cannot use them directly to hold a turn open. Orchestration obtains a separate Keycloak client-credentials token for internal Communication turn claim/complete/release calls and LLM Gateway requests. The LLM Gateway accepts only the Orchestration client (plus the dedicated Prometheus scraper for its metrics endpoint). The API Gateway has no `/api/v1/llm/**` route.

Local host-run services use loopback HTTP. A deployed environment must protect internal service traffic with TLS in addition to validating the service JWT.

## Idempotency and recovery

The Communication schema owns `conversation_turn`, its idempotency key/content hash, state and time-limited processing claim. The turn table and message rows are written only by Communication Service. Same key and same content reuses the reservation. Same key with different content conflicts. A completed turn returns the stored assistant row without invoking a model. A per-conversation database lock, partial unique indexes and claim token/lease ensure at most one active generation and one persisted assistant response for a turn.

The user row commits before generation. Provider or orchestration failure releases the claim when possible, leaving the same key retryable. Assistant persistence failure returns an error and does not report completion. If the process dies after model generation but before assistant persistence, a retry can invoke the model again. Database constraints prevent duplicate persisted assistant rows; the platform does not promise exactly-once model invocation.

## Limits and provider selection

| Setting | Default | Environment variable |
|---|---:|---|
| Recent history | 20 messages | `AI_MAX_RECENT_MESSAGES` |
| Input message | 8,000 characters | `AI_MAX_INPUT_CHARACTERS` |
| Context | 8,000 tokens | `LLM_CONTEXT_TOKEN_BUDGET` |
| Output | 1,000 tokens | `LLM_MAX_OUTPUT_TOKENS` |
| Provider concurrency | 3 calls | `LLM_MAX_CONCURRENT_REQUESTS` |
| Provider timeout | 75 seconds | `LLM_PROVIDER_TIMEOUT` |
| Orchestration timeout | 85 seconds | `AI_REQUEST_TIMEOUT` |
| Gateway AI response timeout | 90 seconds | `AI_REQUEST_TIMEOUT_MS` |

Ollama is the default (`LLM_PROVIDER=ollama`, `OLLAMA_MODEL=llama3.2:3b`, `OLLAMA_BASE_URL=http://localhost:11434`). Install/start Ollama separately and run `ollama pull llama3.2:3b`. OpenAI can be selected at startup with `LLM_PROVIDER=openai`, `OPENAI_MODEL`, and `OPENAI_API_KEY` in ignored `.env`. Provider switching does not change Orchestration Service code. Provider calls have no automatic retry; a configured provider failure returns a safe error and there is no implicit cross-provider fallback. A caller can retry the same idempotency key to resume a failed turn.

The local realm JSON defines the confidential Orchestration Service client and expects `AI_ORCHESTRATION_CLIENT_SECRET` from ignored `.env`. Keycloak's realm import creates this client for a fresh local realm. Keycloak does not overwrite an already imported realm, so an existing local realm needs this client added or updated in the Admin Console with the same locally configured secret; avoid resetting a shared Keycloak database merely to apply this client change.

## Logging and metrics

No message, prompt, bearer token, client secret, or API key is logged or placed in metric labels. Metrics use bounded labels such as outcome, provider and token kind. Context and usage may be returned to the authenticated caller, but are not persisted as extra model metadata in this milestone. Existing W3C trace propagation applies to service HTTP calls.

## Verification limits

Unit tests use mocked Communication and LLM clients; they do not call paid APIs or a live Ollama model. Communication integration coverage uses PostgreSQL Testcontainers for migration, ownership, idempotency and assistant persistence. The local end-to-end flow additionally requires a running Keycloak realm import, PostgreSQL, active Ollama (or OpenAI configuration), provisioned application user, and all five services.
