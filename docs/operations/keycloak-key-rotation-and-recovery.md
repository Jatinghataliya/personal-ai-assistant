# Keycloak signing keys and recovery

Local Keycloak runs in development mode and persists realm/signing-key state in its separate `keycloak` PostgreSQL database. The realm export is an initial local bootstrap, not the live database after import. Do not use this local setup as production key management.

## Service validation and JWKS refresh

Identity and other configured resource servers use the realm OIDC issuer and JWKS discovery, then validate signature, issuer, expiry and `assistant-api` audience. Nimbus/Spring Security caches discovered keys and refreshes when a token presents an unknown `kid`. The automated decoder test serves a new key after initial discovery and verifies a token signed by that key; the Keycloak integration test uses the imported realm. Existing tokens signed by a retired key remain valid only while the verification key is still available and the token has not expired.

## Local rotation procedure

1. Back up the `keycloak` database using [backup and restore](backup-and-restore.md).
2. Use the Keycloak Admin Console on loopback to add/activate a new realm signing key and retain the previous key as a verification key during overlap. Do not delete the old key while unexpired tokens can still reference it.
3. Obtain a token from the local realm and inspect only non-secret JWT header/claims locally: confirm the new `kid`, expected issuer and `assistant-api` audience. Never paste the token into logs, tickets or online decoders.
4. Confirm the published JWKS includes the new public key at `http://localhost:8180/realms/personal-assistant-local/protocol/openid-connect/certs` and that an authenticated request validates through each service.
5. Remove the old key only after the approved token lifetime plus clock-skew window and verification of dependent services. Recheck OIDC discovery/JWKS and service readiness.

M7 does not define a production rotation cadence, overlap period, hardware-backed key store, admin approval flow, or emergency compromise procedure; these need a security/operations decision before production.

## Recovery

Restore Keycloak only from its separate database backup into an isolated instance, with Keycloak stopped. Start it, wait for `/health/ready`, verify realm discovery and JWKS, and validate a newly issued token through a service. Treat loss or rollback of signing-key state as a potential forced reauthentication event. Do not restore an old database over the only current copy.
