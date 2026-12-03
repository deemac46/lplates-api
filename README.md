# lplates-api

Spring Boot API for L-Plates. It owns users, instructor profiles, lessons, pricing, feedback,
EDT progress and payment state, and it is the only program that opens its database.
The Django web client reaches all of this over HTTP and keeps its own separate database.

The entry point is `lplates\src\main\java\com\dmc\lplates\LplatesApplication.java`.
Endpoints are described in `lplates\API_REFERENCE.md` and `lplates\openapi.yaml`.

## Configuration

| Setting | Purpose |
|---|---|
| `LPLATES_DATABASE_URL` | JDBC URL of the SQLite database (`app.database.url`) |
| `LPLATES_SERVICE_TOKEN` | Shared secret for the web client's `/internal/payments` calls (`app.service.token`, 32+ characters). Blank disables those endpoints. |
| `LPLATES_CORS_ORIGINS` | Browser origins allowed to call the API (`app.cors.allowed-origin-patterns`). Defaults to `localhost` and `127.0.0.1` on any port, for the Expo web preview. Set it to the real web origins when hosting, or to nothing to switch CORS off. |
| `mockdata.enabled` | Seed mock data when the database is empty |
| `mockdata.reset` | Start once with `--mockdata.reset=true` to back up, wipe and reseed the API's tables |
| `app.bootstrap-admin.password` | Password for the initial `admin`, created only when there are no users. The local-development default is `admin123`; staging requires a separate secret. Changing this setting does not rotate an existing account's password. |

Local secrets can go in a git-ignored `lplates\application-local.properties`, for example
`app.service.token=<the same value as the web client's LPLATES_SERVICE_TOKEN>`.

## Staging deployment

The current disposable Oracle staging endpoint is `https://144-21-56-122.sslip.io`.
It has an independent database and demo accounts, not a copy of local user data.
Credentials and off-VM backups are kept outside this repository.

`lplates/compose.staging.yml` runs one API container behind Caddy with automatic HTTPS.
It is separate from the old MySQL-oriented `docker-compose.yml`; do not use that file for staging.
The staging profile disables mock seeding/reset and Swagger, and requires unique credentials.
Use a new staging database, never the developer's database or real user data.

1. Build and test the JAR in `lplates`: `.\mvnw.cmd clean verify`.
2. On the Linux server, keep `Dockerfile`, `compose.staging.yml`, `Caddyfile`, and
   `target/lplates-0.0.1-SNAPSHOT.jar` together in a deployment directory.
3. Create a server-only `.env.staging`, readable only by its owner, with:

   ```dotenv
   STAGING_HOST=staging-api.your-domain.example
   LPLATES_JWT_SECRET=<a cryptographically random secret of at least 64 ASCII characters>
   LPLATES_BOOTSTRAP_ADMIN_PASSWORD=<a different cryptographically random password>
   LPLATES_CORS_ORIGINS=http://localhost:[*],http://127.0.0.1:[*]
   ```

4. Point the hostname at the VM. Allow inbound TCP 80/443 through the cloud and host
   firewalls; restrict SSH (TCP 22) to trusted source addresses. Do not expose TCP 8080.
5. Run `sudo docker compose --env-file .env.staging -f compose.staging.yml up -d --build`.
   Check `ps` and `logs` using the same options, then request
   `https://<hostname>/instructors/public` (initially `[]`).

SQLite and uploads live in the named volume `lplates-staging_api_data`, outside the image.
The API runs as an unprivileged user; Caddy alone publishes ports. The service-token endpoints
are disabled and blocked at the proxy. The health check exercises a real database read.
Update by uploading a newly tested JAR and running the same Compose command.
Never use `docker compose down -v`: it deletes persistent data and HTTPS certificate state.
An image rollback does not roll back Flyway migrations; take a backup before updates.

Back up the API volume and retain a copy outside the VM. For a consistent SQLite/file backup,
stop the API, archive the entire API volume (including database sidecar files and uploads),
and restart it even if the backup command fails. Protect backups like credentials.
Restoring requires stopping the API and preserving file ownership (UID/GID 10001).
Caddy's certificate storage also persists in its own volumes.

Do not point Expo at staging until HTTPS and API checks pass. A free dynamic-DNS hostname is
suitable for disposable testing, but depends on that provider and on the VM's current public IP.
It is not a substitute for a domain and reliable infrastructure before production.

## Schema changes

The schema is defined by Flyway migrations and applied at startup:

- `V1__Baseline` and `V2__InstructorSingleOwner` (Java, in `database/migration`) bring any
  database from before Flyway to the current schema.
- Every later change is a SQL file: `lplates\src\main\resources\db\migration\V3__description.sql`,
  `V4__...`, and so on. Never edit a migration that has run; add the next one.

See "Changing the schema" in `lplates\API_REFERENCE.md` for the three steps to add a field.

## Tests

From `lplates`:

```powershell
.\mvnw.cmd test
```

Tests use disposable databases only. `SchemaMigrationContractTest` upgrades a database built from
the pre-Flyway shared schema (`src\test\resources\legacy\shared-dev-schema.sql`) and checks that
rows, IDs and names survive. For the cross-stack check, run the web client's
`scripts\test-architecture.ps1`; it has this project export real HTTP responses and makes the
client parse them.

The Insomnia collection under `insomnia` is a manual request reference only.
