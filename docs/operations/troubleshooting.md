# Local platform troubleshooting

Run commands from the repository root. Compose file: `infrastructure/docker/docker-compose.yml`; local `.env` must exist and must never be pasted into logs or tickets.

## PostgreSQL and Flyway

```powershell
docker compose -f infrastructure/docker/docker-compose.yml ps postgres
docker compose -f infrastructure/docker/docker-compose.yml logs --tail 100 postgres
docker compose -f infrastructure/docker/docker-compose.yml exec postgres pg_isready -U $env:POSTGRES_ADMIN_USER -d postgres
```

If unhealthy, check Docker disk/memory, port 5432 conflicts and initialization logs. Init scripts only run on an empty volume; changing `.env` does not alter existing users/passwords. Do not use `down -v` to fix credentials unless you intend to delete all local DB data. For Flyway failure, inspect Identity/Communication logs, verify each service's migrator URL/user and schema, inspect its `flyway_schema_history`, and fix the migration forward; never edit an applied migration or grant DDL to runtime users.

## RabbitMQ

```powershell
docker compose -f infrastructure/docker/docker-compose.yml ps rabbitmq
docker compose -f infrastructure/docker/docker-compose.yml exec rabbitmq rabbitmq-diagnostics -q ping
```

Management UI is `http://localhost:15672`; Prometheus metrics are on `localhost:15692`. Check local vhost/user env names (`RABBITMQ_VHOST`, `RABBITMQ_USER`) without printing passwords. A publisher confirmation timeout, nack or mandatory return is an operation failure in the publisher API, not success. Restart the container only after preserving volume state; there are no application consumers yet.

## Keycloak and JWT

```powershell
docker compose -f infrastructure/docker/docker-compose.yml ps keycloak
Invoke-RestMethod http://localhost:9000/health/ready
Invoke-RestMethod http://localhost:8180/realms/personal-assistant-local/.well-known/openid-configuration
Invoke-RestMethod http://localhost:8180/realms/personal-assistant-local/protocol/openid-connect/certs
```

Check issuer exactly matches `KEYCLOAK_ISSUER_URI`, audience is `assistant-api`, system clocks are correct, and the public key for the token `kid` appears in JWKS. Never include bearer tokens or client secrets in support output. For service validation errors, distinguish malformed/expired/signature/issuer/audience failures from a temporary discovery/JWKS network failure.

## Gateway and telemetry

Gateway runs on `localhost:8080`; downstream services use 8081–8084. Check the service's `/actuator/health/readiness`, Gateway and downstream logs, configured service URL, then compare response time to the 2-second connect and 5-second response limits. Write calls are not retried.

Start optional telemetry using `docker compose -f infrastructure/docker/docker-compose.yml --profile observability up -d`. Prometheus is `localhost:9090`, Grafana `localhost:3000`, Collector health `localhost:13133`. Check `docker compose ... ps prometheus grafana otel-collector` and logs; Prometheus service scrapes use Keycloak client credentials from local environment. Do not expose secrets while debugging. The Collector uses a no-op trace exporter, so it deliberately stores no trace history.
