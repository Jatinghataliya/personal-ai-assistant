#!/usr/bin/env bash
set -Eeuo pipefail

: "${APP_DB_NAME:?APP_DB_NAME is required}"
: "${APP_DB_OWNER:?APP_DB_OWNER is required}"
: "${APP_DB_OWNER_PASSWORD:?APP_DB_OWNER_PASSWORD is required}"
: "${KEYCLOAK_DB_NAME:?KEYCLOAK_DB_NAME is required}"
: "${KEYCLOAK_DB_USER:?KEYCLOAK_DB_USER is required}"
: "${KEYCLOAK_DB_PASSWORD:?KEYCLOAK_DB_PASSWORD is required}"

psql --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" --set=ON_ERROR_STOP=1 \
  --set=app_db_name="$APP_DB_NAME" \
  --set=app_db_owner="$APP_DB_OWNER" \
  --set=app_db_owner_password="$APP_DB_OWNER_PASSWORD" \
  --set=keycloak_db_name="$KEYCLOAK_DB_NAME" \
  --set=keycloak_db_user="$KEYCLOAK_DB_USER" \
  --set=keycloak_db_password="$KEYCLOAK_DB_PASSWORD" <<'SQL'
SELECT format('CREATE ROLE %I LOGIN PASSWORD %L', :'app_db_owner', :'app_db_owner_password') \gexec
SELECT format('CREATE DATABASE %I OWNER %I', :'app_db_name', :'app_db_owner') \gexec
SELECT format('CREATE ROLE %I LOGIN PASSWORD %L', :'keycloak_db_user', :'keycloak_db_password') \gexec
SELECT format('CREATE DATABASE %I OWNER %I', :'keycloak_db_name', :'keycloak_db_user') \gexec
SQL
