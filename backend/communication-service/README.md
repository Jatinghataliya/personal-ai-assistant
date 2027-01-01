# Communication Service: M9 conversations

Communication Service owns the `communication` PostgreSQL schema and is the system of record for conversation metadata and message history. It validates Keycloak JWT signature, issuer, expiry and `assistant-api` audience itself. Before each business operation it calls Identity Service's `GET /api/v1/identity/me/authorization` with the same bearer token and requires an active application identity. Identity lookup failures return `503`; unprovisioned and inactive identities are denied. Every repository operation scopes by the application user ID returned by Identity.

M9 stores user messages only. It does not call an LLM, publish a business event, create an outbox, or fabricate an assistant response. Deleting a conversation physically deletes it and cascades to its messages in the same PostgreSQL transaction.

## API

The complete OpenAPI contract is in [`contracts/openapi/communication-v1.yaml`](../../contracts/openapi/communication-v1.yaml). All endpoints require a Keycloak bearer access token through the Gateway or when calling the service directly.

| Method | Path | Behavior |
| --- | --- | --- |
| `POST` | `/api/v1/conversations` | Create for the current active user. `201 Created`. |
| `GET` | `/api/v1/conversations?page=0&size=20` | Owner-only metadata page, updated descending, with message counts. |
| `GET` | `/api/v1/conversations/{id}` | Retrieve owner-only metadata. |
| `PATCH` | `/api/v1/conversations/{id}` | Rename an owned conversation. |
| `DELETE` | `/api/v1/conversations/{id}` | Delete conversation and messages. `204 No Content`. |
| `POST` | `/api/v1/conversations/{id}/messages` | Persist one `USER` message. `201 Created`. |
| `GET` | `/api/v1/conversations/{id}/messages?page=0&size=50` | Owner-only chronological history page. |

Page numbers start at zero; page size is 1–100 and the maximum page number is 100000. Conversation titles are 1–200 nonblank characters. Message content is 1–16000 nonblank characters. A conversation or message not owned by the caller returns the same `404 CONVERSATION_NOT_FOUND` envelope as a missing conversation, preventing resource disclosure.

## Local development

From the repository root, start the local platform dependencies and ensure `.env` contains disposable development credentials as described in the root README. Communication Service needs the `communication_runtime` database credentials, `communication_migrator` credentials and `IDENTITY_SERVICE_URL` (default `http://localhost:8081`). Start Identity Service and the API Gateway as well. Run:

```powershell
./mvnw.cmd -pl backend/communication-service -am spring-boot:run
```

Then start the web app from `frontend/web`. Sign in with a provisioned active application user, create a conversation, send a message, reload the page, and verify the same conversation and message history return. A second active user should receive 404 for every operation on the first user's conversation.

## Verification

```powershell
./mvnw.cmd -pl backend/communication-service -am test
```

The suite includes PostgreSQL Testcontainers migration and API tests, service unit tests, and a local OIDC/JWKS fixture that verifies signature, issuer, expiry and audience validation.
