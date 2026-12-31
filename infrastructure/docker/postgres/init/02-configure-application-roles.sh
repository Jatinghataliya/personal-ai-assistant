#!/usr/bin/env bash
set -Eeuo pipefail

: "${APP_DB_NAME:?APP_DB_NAME is required}"
: "${APP_DB_OWNER:?APP_DB_OWNER is required}"
: "${IDENTITY_DB_MIGRATOR_USER:?IDENTITY_DB_MIGRATOR_USER is required}"
: "${IDENTITY_DB_MIGRATOR_PASSWORD:?IDENTITY_DB_MIGRATOR_PASSWORD is required}"
: "${IDENTITY_DB_RUNTIME_USER:?IDENTITY_DB_RUNTIME_USER is required}"
: "${IDENTITY_DB_RUNTIME_PASSWORD:?IDENTITY_DB_RUNTIME_PASSWORD is required}"
: "${COMMUNICATION_DB_MIGRATOR_USER:?COMMUNICATION_DB_MIGRATOR_USER is required}"
: "${COMMUNICATION_DB_MIGRATOR_PASSWORD:?COMMUNICATION_DB_MIGRATOR_PASSWORD is required}"
: "${COMMUNICATION_DB_RUNTIME_USER:?COMMUNICATION_DB_RUNTIME_USER is required}"
: "${COMMUNICATION_DB_RUNTIME_PASSWORD:?COMMUNICATION_DB_RUNTIME_PASSWORD is required}"
: "${KEYCLOAK_DB_NAME:?KEYCLOAK_DB_NAME is required}"
: "${KEYCLOAK_DB_USER:?KEYCLOAK_DB_USER is required}"

psql --username "$POSTGRES_USER" --dbname "$APP_DB_NAME" --set=ON_ERROR_STOP=1 \
  --set=app_db_name="$APP_DB_NAME" \
  --set=app_db_owner="$APP_DB_OWNER" \
  --set=identity_migrator="$IDENTITY_DB_MIGRATOR_USER" \
  --set=identity_migrator_password="$IDENTITY_DB_MIGRATOR_PASSWORD" \
  --set=identity_runtime="$IDENTITY_DB_RUNTIME_USER" \
  --set=identity_runtime_password="$IDENTITY_DB_RUNTIME_PASSWORD" \
  --set=communication_migrator="$COMMUNICATION_DB_MIGRATOR_USER" \
  --set=communication_migrator_password="$COMMUNICATION_DB_MIGRATOR_PASSWORD" \
  --set=communication_runtime="$COMMUNICATION_DB_RUNTIME_USER" \
  --set=communication_runtime_password="$COMMUNICATION_DB_RUNTIME_PASSWORD" \
  --set=keycloak_db_name="$KEYCLOAK_DB_NAME" \
  --set=keycloak_db_user="$KEYCLOAK_DB_USER" <<'SQL'
SELECT format('CREATE ROLE %I LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT PASSWORD %L', :'identity_migrator', :'identity_migrator_password')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = :'identity_migrator') \gexec
SELECT format('ALTER ROLE %I LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT PASSWORD %L', :'identity_migrator', :'identity_migrator_password') \gexec
SELECT format('CREATE ROLE %I LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT PASSWORD %L', :'identity_runtime', :'identity_runtime_password')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = :'identity_runtime') \gexec
SELECT format('ALTER ROLE %I LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT PASSWORD %L', :'identity_runtime', :'identity_runtime_password') \gexec
SELECT format('CREATE ROLE %I LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT PASSWORD %L', :'communication_migrator', :'communication_migrator_password')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = :'communication_migrator') \gexec
SELECT format('ALTER ROLE %I LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT PASSWORD %L', :'communication_migrator', :'communication_migrator_password') \gexec
SELECT format('CREATE ROLE %I LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT PASSWORD %L', :'communication_runtime', :'communication_runtime_password')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = :'communication_runtime') \gexec
SELECT format('ALTER ROLE %I LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT PASSWORD %L', :'communication_runtime', :'communication_runtime_password') \gexec

SELECT format('CREATE SCHEMA identity AUTHORIZATION %I', :'identity_migrator')
WHERE NOT EXISTS (SELECT FROM information_schema.schemata WHERE schema_name = 'identity') \gexec
SELECT format('ALTER SCHEMA identity OWNER TO %I', :'identity_migrator') \gexec
SELECT format('CREATE SCHEMA communication AUTHORIZATION %I', :'communication_migrator')
WHERE NOT EXISTS (SELECT FROM information_schema.schemata WHERE schema_name = 'communication') \gexec
SELECT format('ALTER SCHEMA communication OWNER TO %I', :'communication_migrator') \gexec

REVOKE ALL PRIVILEGES ON DATABASE :"app_db_name" FROM PUBLIC;
GRANT CONNECT ON DATABASE :"app_db_name" TO :"app_db_owner", :"identity_migrator", :"identity_runtime", :"communication_migrator", :"communication_runtime";
REVOKE ALL ON SCHEMA public FROM PUBLIC;
REVOKE ALL ON SCHEMA public FROM :"identity_migrator", :"identity_runtime", :"communication_migrator", :"communication_runtime";

REVOKE ALL ON SCHEMA identity FROM PUBLIC;
REVOKE ALL ON SCHEMA identity FROM :"communication_migrator", :"communication_runtime";
GRANT USAGE ON SCHEMA identity TO :"identity_runtime";
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA identity TO :"identity_runtime";
GRANT USAGE, SELECT, UPDATE ON ALL SEQUENCES IN SCHEMA identity TO :"identity_runtime";
ALTER DEFAULT PRIVILEGES FOR ROLE :"identity_migrator" IN SCHEMA identity GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO :"identity_runtime";
ALTER DEFAULT PRIVILEGES FOR ROLE :"identity_migrator" IN SCHEMA identity GRANT USAGE, SELECT, UPDATE ON SEQUENCES TO :"identity_runtime";
SELECT format('REVOKE ALL PRIVILEGES ON TABLE identity.identity_flyway_schema_history FROM %I', :'identity_runtime')
WHERE to_regclass('identity.identity_flyway_schema_history') IS NOT NULL \gexec

REVOKE ALL ON SCHEMA communication FROM PUBLIC;
REVOKE ALL ON SCHEMA communication FROM :"identity_migrator", :"identity_runtime";
GRANT USAGE ON SCHEMA communication TO :"communication_runtime";
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA communication TO :"communication_runtime";
GRANT USAGE, SELECT, UPDATE ON ALL SEQUENCES IN SCHEMA communication TO :"communication_runtime";
ALTER DEFAULT PRIVILEGES FOR ROLE :"communication_migrator" IN SCHEMA communication GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO :"communication_runtime";
ALTER DEFAULT PRIVILEGES FOR ROLE :"communication_migrator" IN SCHEMA communication GRANT USAGE, SELECT, UPDATE ON SEQUENCES TO :"communication_runtime";
SELECT format('REVOKE ALL PRIVILEGES ON TABLE communication.communication_flyway_schema_history FROM %I', :'communication_runtime')
WHERE to_regclass('communication.communication_flyway_schema_history') IS NOT NULL \gexec
SQL

psql --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" --set=ON_ERROR_STOP=1 \
  --set=keycloak_db_name="$KEYCLOAK_DB_NAME" \
  --set=keycloak_db_user="$KEYCLOAK_DB_USER" <<'SQL'
REVOKE ALL PRIVILEGES ON DATABASE :"keycloak_db_name" FROM PUBLIC;
GRANT CONNECT ON DATABASE :"keycloak_db_name" TO :"keycloak_db_user";
SQL
