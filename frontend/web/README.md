# Personal Assistant Web

React + TypeScript frontend foundation for the Personal AI Assistant. The UI currently provides authenticated workspace navigation, current account information, and honest empty states. Conversation creation, projects, AI replies, and profile editing are outside M8.

## Local setup

Use Node 24 (`.nvmrc`). Start the existing Docker Compose infrastructure, then run Identity Service and API Gateway from separate terminals using the repository's local environment instructions. Provision the first local OWNER through the operator bootstrap procedure in the root README before expecting an active account in the browser.

From the repository root, copy the public local frontend settings:

```powershell
Copy-Item frontend/web/.env.example frontend/web/.env.local
```

Then start the app:

```powershell
cd frontend/web
npm ci
npm run dev
```

Open `http://localhost:5173`. `.env.local` contains only public browser configuration. Do not place a client secret, bootstrap token, database credential, or provider key in a `VITE_` variable.

## Authentication and browser storage

The public `personal-assistant-web` client uses Authorization Code + PKCE S256. The configured callback and post-logout redirect match the imported local realm. The browser never uses password grant or a client secret.

`oidc-client-ts` has an explicit in-memory user store for the OIDC user object, including access and rotating refresh tokens. Its separate state store uses `sessionStorage` for the short-lived authorization transaction and PKCE verifier required across the top-level redirect. It is consumed by the callback. No access or refresh token is written to `localStorage` or `sessionStorage`; tests verify that boundary. Do not serialize or log the in-memory user object.

Refresh is coordinated through one in-flight promise. The installed `oidc-client-ts` 3.5.0 has no `useRefreshToken` manager setting; `signinSilent({ forceIframeAuth: false })` is its supported control. The app calls this only after confirming that the in-memory user has a refresh token, so renewal uses the refresh-token grant and never starts an iframe. The rotated refresh token returned by Keycloak is stored with the updated user in memory. If refresh fails, the app clears the in-memory user and starts a new top-level authorization redirect. If the page reloads, memory is intentionally empty; authorization restarts and an active Keycloak SSO session can return the user without another credential prompt. Logout uses the discovered OIDC end-session endpoint and the realm's registered post-logout URI.

The frontend does not decode JWTs to decide roles or account status. Gateway and backend resource servers validate issuer, signature, lifetime and the `assistant-api` audience. Identity Service is authoritative for application identity and roles.

## Identity states and API behavior

After OIDC authentication, the app calls `GET /api/v1/identity/me/authorization` through the Gateway. An `ACTIVE` account then loads `GET /api/v1/identity/me`. The OWNER badge comes from the authorization response.

| State                        | Source                                                                                           | UI behavior                                                                         |
| ---------------------------- | ------------------------------------------------------------------------------------------------ | ----------------------------------------------------------------------------------- |
| Unauthenticated              | No in-memory OIDC user                                                                           | Protected routes reach the login route, which starts a top-level Keycloak redirect. |
| Authenticated, unprovisioned | Authorization status `UNPROVISIONED`, or the exact `IDENTITY_NOT_PROVISIONED` ProblemDetail code | Explain that an operator must provision the application profile; provide sign-out.  |
| Active                       | Authorization status and profile are `ACTIVE`                                                    | Show the workspace and read-only account details.                                   |
| Disabled/suspended           | Authorization status is not `ACTIVE`, or ProblemDetail code `ACCOUNT_NOT_ACTIVE`                 | Do not render the workspace; explain that access is paused.                         |
| Identity Service unavailable | Network error, timeout, or service error                                                         | Show a retry action without assuming the account is disabled.                       |
| Other access denied          | An authorization error with a different code                                                     | Show the specific access error and offer a fresh sign-in.                           |

HTTP status alone does not decide lifecycle state. The Identity `code` is used where provided. API requests use `credentials: omit`, a bearer header, and an eight-second timeout.

## Tests and validation

```powershell
npm run lint
npm test
npm run build
npm run format:check
```

Tests cover login redirect and callback behavior, in-memory user storage, session-state and PKCE-verifier persistence across redirect, absence of stored access/refresh tokens, reload reauthorization, concurrent refresh, refresh failure, profile/role display, API headers/errors, and explicit identity states. Wrong issuer and audience validation belongs to the backend resource-server boundary; the existing Identity JWT decoder tests cover both. The frontend treats a Gateway `401` as an authentication rejection and does not attempt to validate a JWT itself.

## Local Keycloak integration procedure

1. Start PostgreSQL, RabbitMQ and Keycloak using the root Compose instructions. Run Identity Service and API Gateway using the same local issuer and API audience.
2. Create a named local Keycloak user through the Admin Console. Follow the root README's controlled owner-bootstrap procedure; the frontend never performs bootstrap and never receives the bootstrap token.
3. Start this app and sign in. Confirm the browser returns through `/auth/callback`, `/api/v1/identity/me/authorization` and `/api/v1/identity/me` succeed through port 8080, and the profile displays the Identity-owned OWNER role.
4. Reload the page. Confirm it starts a top-level authorization redirect and the active Keycloak SSO session restores the app without asking for credentials again.
5. In browser storage tools, confirm no access or refresh token exists in local or session storage. A temporary state/PKCE record may exist in session storage during the redirect and should be gone after callback completion. Avoid copying token or state values into logs or screenshots.
6. Sign out and confirm Keycloak ends its SSO session and returns to the app's registered post-logout URI. A later visit should require a fresh Keycloak sign-in.

For backend rejection checks, the existing Identity decoder test cases `rejectsWrongIssuer` and `rejectsWrongAudience` run with:

```powershell
cd ../..
.\mvnw.cmd -pl backend\identity-service -am test
```
