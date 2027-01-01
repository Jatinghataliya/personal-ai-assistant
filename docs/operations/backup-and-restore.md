# Local backup and restore

This runbook covers the Docker Compose development stack. It is not a production disaster-recovery plan and makes no RPO/RTO promise. Keep backup files encrypted, access-controlled, and outside Git. Do not put passwords in command arguments or shell history.

## PostgreSQL logical backups

The application and Keycloak databases are separate databases on the same PostgreSQL server. Back them up independently. Run from the repository root with the Compose stack healthy and `.env` populated:

```powershell
$compose = 'infrastructure/docker/docker-compose.yml'
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$container = (docker compose -f $compose ps -q postgres).Trim()
if (-not $container) { throw 'postgres container is not running' }
docker compose -f $compose exec -T postgres sh -lc 'pg_dump -U "$POSTGRES_USER" -Fc personal_assistant -f /tmp/personal_assistant.dump'
if ($LASTEXITCODE -ne 0) { throw 'application database backup failed' }
docker cp "${container}:/tmp/personal_assistant.dump" ".\personal_assistant-$stamp.dump"
docker compose -f $compose exec -T postgres sh -lc 'pg_dump -U "$POSTGRES_USER" -Fc keycloak -f /tmp/keycloak.dump'
if ($LASTEXITCODE -ne 0) { throw 'Keycloak database backup failed' }
docker cp "${container}:/tmp/keycloak.dump" ".\keycloak-$stamp.dump"
docker compose -f $compose exec -T postgres rm -f /tmp/personal_assistant.dump /tmp/keycloak.dump
Get-FileHash ".\personal_assistant-$stamp.dump" -Algorithm SHA256
Get-FileHash ".\keycloak-$stamp.dump" -Algorithm SHA256
```

The first hash command's filename should match the generated `personal_assistant-$stamp.dump`; use the exact same name. Store hashes beside the encrypted backups. Do not copy a live PostgreSQL volume as a substitute for a consistent logical backup. `pg_dump` does not include cluster roles; retain the approved role/bootstrap procedure and the protected local secret store separately.

RabbitMQ's named volume persists broker state, but copying it while RabbitMQ is running is not a consistent backup. The foundation currently has no application queues or business events. For local recovery, recreate broker topology from versioned application configuration and keep no expectation that transient messages can be recovered. A production broker backup/restore design remains open.

## Verify a backup

Check the dump is non-empty and inspect its archive table without restoring over a working database:

```powershell
docker cp ".\personal_assistant-<timestamp>.dump" "${container}:/tmp/verify.dump"
docker compose -f $compose exec -T postgres pg_restore --list /tmp/verify.dump | Select-Object -First 20
if ($LASTEXITCODE -ne 0) { throw 'application dump is not a readable pg_dump archive' }
```

For meaningful recovery evidence, restore to a disposable database in an isolated local stack and run the service migration/integration tests. Do not test restore against the only copy of local data.

## Restore

Stop Identity, Communication, and Keycloak before restoring their databases. Restore each archive into a clean, disposable instance created with the repository's PostgreSQL initialization scripts. Restore the application database and Keycloak database separately; do not point either service at the other's database. Use the matching database owner role from the protected `.env` and enter its password only through a secure local prompt/secret mechanism. `pg_restore --clean` is destructive and must only target a verified disposable database.

After restore, verify database names and role/schema grants, start Keycloak and confirm readiness plus OIDC discovery/JWKS, start Identity and Communication, then check `/actuator/health/readiness` and run `mvnw.cmd -pl backend/identity-service,backend/communication-service -am verify`. Review Flyway history and service logs for errors. Do not delete the source backup until the restored services pass these checks.

## Local archive round-trip evidence

**2027-01-01:** A disposable Compose PostgreSQL project was initialized with generated local-only credentials. Distinct probe tables were seeded in `personal_assistant` and `keycloak`; both databases were dumped with `pg_dump -Fc`, restored with `pg_restore --exit-on-error` into separately created empty databases, and the probe values were queried successfully from both restored databases. The temporary dumps, credentials, containers, volumes, and network were removed after verification.

This demonstrates custom-format archive creation and database-level restoration for both configured databases. The Keycloak DB contained only the synthetic probe in this drill; a running Keycloak instance, real realm/session data, service startup after restore, role/grant recovery, and production disaster recovery were not exercised. Keep those checks in the restore procedure above for a full service-level recovery drill.

Automated tests also exercise clean initialization, migrations, migration failure, repeated startup, and upgrade fixtures. This local archive round trip is not a production recovery guarantee or an RPO/RTO commitment.
