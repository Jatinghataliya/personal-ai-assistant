# Run the Personal AI Assistant Locally

This guide starts the local infrastructure, backend services, frontend and (optionally) observability tools on Windows. It assumes the repository has already been cloned and the launcher is run from the repository root.

## Prerequisites

- Docker Desktop with Docker Compose v2, running.
- JDK 21 available as `java.exe` on `PATH`.
- Node.js and npm available as `npm.cmd` on `PATH`.
- PowerShell 5.1 or later.
- Ollama installed for local AI generation, unless OpenAI is configured instead.

## First-time setup

1. Create the ignored local environment file:

   ```powershell
   Copy-Item .env.example .env
   ```

2. Edit `.env`. Set every blank password/secret to a unique disposable local value. At minimum, set PostgreSQL admin/owner and service database passwords, RabbitMQ password, Keycloak bootstrap admin password, `KEYCLOAK_IDENTITY_ADMIN_CLIENT_SECRET`, `AI_ORCHESTRATION_CLIENT_SECRET`, and `IDENTITY_BOOTSTRAP_TOKEN`. Do not use production credentials or commit `.env`.

3. Install frontend dependencies once:

   ```powershell
   Push-Location frontend/web
   Copy-Item .env.example .env.local
   npm.cmd ci
   Pop-Location
   ```

   `.env.local` contains public local OIDC/API URLs only. Do not add client secrets there.

4. For the default Ollama provider, install Ollama and fetch the configured model once:

   ```powershell
   ollama pull llama3.2:3b
   ```

   If Ollama is already running as a Windows background service, the launcher uses it. Otherwise, when the CLI is installed, the launcher opens an Ollama terminal. To use OpenAI, set `LLM_PROVIDER=openai` and `OPENAI_API_KEY` in `.env` instead.

## Start the application

From the repository root, start the platform:

```powershell
powershell.exe -ExecutionPolicy Bypass -File .\infrastructure\docker\start-local.ps1
```

The launcher validates the Compose configuration, starts PostgreSQL, RabbitMQ and Keycloak, then opens separate PowerShell windows for Identity, Communication, LLM Gateway, AI Orchestration, API Gateway and the frontend. It waits for backend health endpoints and leaves each service window open for logs. On first startup, Maven may take a few minutes to download dependencies, compile, and run Flyway migrations.

To start Prometheus, Grafana and the OpenTelemetry Collector too:

```powershell
powershell.exe -ExecutionPolicy Bypass -File .\infrastructure\docker\start-local.ps1 -Observability
```

The optional profile needs `PROMETHEUS_OAUTH_CLIENT_SECRET` and `GRAFANA_ADMIN_PASSWORD` set in `.env`.

## Local URLs

| Component | URL |
| --- | --- |
| Web application | `http://localhost:5173` |
| API Gateway | `http://localhost:8080` |
| Keycloak | `http://localhost:8180` |
| RabbitMQ management | `http://localhost:15672` |
| Identity health | `http://localhost:8081/actuator/health` |
| Communication health | `http://localhost:8082/actuator/health` |
| AI Orchestration health | `http://localhost:8083/actuator/health` |
| LLM Gateway health | `http://localhost:8084/actuator/health` |
| Grafana (optional) | `http://localhost:3000` |
| Prometheus (optional) | `http://localhost:9090` |

The Keycloak bootstrap admin username and password come from `.env`. RabbitMQ management uses `RABBITMQ_USER` and `RABBITMQ_PASSWORD`. Grafana uses `GRAFANA_ADMIN_USER` and `GRAFANA_ADMIN_PASSWORD`.

## First user and OWNER access

Keycloak authenticates users, while Identity Service owns application profiles and roles. A Keycloak login alone does not create an application profile or grant OWNER.

1. Open Keycloak at `http://localhost:8180/admin` and sign in with `KEYCLOAK_BOOTSTRAP_ADMIN_USER` and `KEYCLOAK_BOOTSTRAP_ADMIN_PASSWORD` from `.env`.
2. Select the `personal-assistant-local` realm and explicitly create the initial local user. Set a temporary password and require the user to change it on first login if appropriate.
3. Copy that Keycloak user's ID (the token subject) from the user details page.
4. From a PowerShell window at the repository root, call the one-time bootstrap endpoint. Replace the subject placeholder; the token stays in the process environment and is not printed:

   ```powershell
   $bootstrapBody = @{ subject = '<Keycloak user ID>' } | ConvertTo-Json
   Invoke-RestMethod -Method Post `
     -Uri 'http://localhost:8081/api/v1/identity/bootstrap/owner' `
     -Headers @{ 'X-Identity-Bootstrap-Token' = $env:IDENTITY_BOOTSTRAP_TOKEN } `
     -ContentType 'application/json' -Body $bootstrapBody
   ```

   If the current PowerShell window does not have `.env` values loaded, run the following first (it does not print values):

   ```powershell
   Get-Content .env | ForEach-Object {
       if ($_ -match '^\s*([^#=\s]+)\s*=(.*)$') {
           [Environment]::SetEnvironmentVariable($matches[1], $matches[2].Trim().Trim('"').Trim("'"), 'Process')
       }
   }
   ```

The bootstrap endpoint refuses to run after an active OWNER exists. Keep the bootstrap token private and rotate/remove it after provisioning. The app can then be opened at `http://localhost:5173` and used with the provisioned Keycloak user.

## Stop the application

In each application terminal, press `Ctrl+C`. Then stop the infrastructure containers from the repository root:

```powershell
docker.exe compose --env-file .env -f infrastructure/docker/docker-compose.yml down
```

This keeps the PostgreSQL and RabbitMQ data volumes. To remove all local database and broker data as well, use `down -v`; this is destructive and should only be used when a fresh local environment is intended.

## Troubleshooting

- **Compose says an environment value is missing:** Check the named setting in `.env`; do not leave required passwords/secrets blank.
- **Docker connection or port error:** Start Docker Desktop and check whether ports `5432`, `5672`, `8180`, `8080`–`8084`, `5173`, or `15672` are already in use.
- **A backend terminal exits:** Read that service's terminal output. PostgreSQL and Keycloak must be healthy first; database credentials, migrations, or Java version are common causes.
- **The launcher times out waiting for health:** The application terminal stays open. Check its logs and retry after correcting the issue; Maven's first startup may need time to download dependencies.
- **Login returns to Keycloak or the app reports an OIDC error:** Confirm the frontend `.env.local` values match `frontend/web/.env.example`, and that Keycloak is available at port 8180 with the `personal-assistant-local` realm imported.
- **Identity reports UNPROVISIONED:** Complete the explicit OWNER bootstrap steps above for the Keycloak user's exact subject. Do not grant an OWNER role in Keycloak as a workaround.
- **AI generation fails with Ollama:** Confirm `http://localhost:11434` responds and the model from `OLLAMA_MODEL` is installed (`ollama list`; install with `ollama pull llama3.2:3b` for the default).

For architecture, API behavior and detailed environment settings, see the root [README](../../README.md), [M10 conversation guide](m10-ai-powered-conversations.md), and [Phase 1 platform specification](phase-1-core-platform-foundation.md).
