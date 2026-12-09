# Database environments and migrations (CFP-01)

| Profile | Selected | Flyway locations | Data |
|---|---|---|---|
| `dev`, `test` | **Explicitly only** (`SPRING_PROFILES_ACTIVE=dev`, `@ActiveProfiles("test")`) | `db/migration` (V1-V9, frozen) + `db/schema` + `db/fixtures` | Demo tenants, users, work orders |
| `non-local` | Explicitly (`SPRING_PROFILES_ACTIVE=non-local`) | `db/baseline` + `db/schema` | Schema + roles + reason codes only |
| none / unknown | - | - | Application refuses to start |
## Rules
- Never edit or add files in `db/migration` (a unit test pins the V1-V9 checksums).
- New schema changes go in `db/schema` as `V10__...sql`, `V11__...sql`, and apply to every environment.
- New demo data goes in `db/fixtures` as idempotent `R__*.sql`, dev/test only.
- Required reference data may be inserted by `db/schema`; demo records may not (a unit test enforces it).
- `db/baseline` is a one-off: do not edit it except to correct a divergence caught by the parity test.

## Upgrading an existing database (no data loss)

Normally nothing is required: V1-V9, their versions and checksums are unchanged. Start the app with
`SPRING_PROFILES_ACTIVE=dev`; Flyway validates and starts.

### If startup fails with "Migration checksum mismatch" / "Validate failed"
**Keep the Compose volume while you diagnose.** A checksum mismatch does not damage data: only the recorded
checksum disagrees with the file. Until the cause is understood and Step 0 (backup) is done, do not run
`docker compose down -v`, `flyway clean`, delete rows from `flyway_schema_history`, or set
`validate-on-migrate: false`.

Removing the volume (`docker compose down -v`) is acceptable only when:
1. the database is **explicitly disposable** (nobody needs its data, for example a scratch database used for
   testing), or
2. it is a **deliberate reset after a verified backup**. Verify the backup first:
   ```powershell
   docker exec careflow-postgres pg_restore --list /tmp/careflow-before-fix.dump | Select-Object -First 5
   ```
   It must list tables without errors, and the `.dump` file must also be copied out of the container
   (Step 0). Only then run `docker compose down -v; docker compose up -d`.
**Step 0 - back up first (always)**
```powershell
docker exec careflow-postgres pg_dump -U careflow -d careflow -Fc -f /tmp/careflow-before-fix.dump
docker cp careflow-postgres:/tmp/careflow-before-fix.dump .\careflow-before-fix.dump
```

**Step 1 - find which migration differs**
```sql
SELECT installed_rank, version, description, checksum, success
FROM flyway_schema_history WHERE version IS NOT NULL ORDER BY installed_rank;
```
Expected (Flyway checksums are line-ending independent, so CRLF/LF is never the cause):

| version | checksum |
|---|---|
| 1 | 699132311 |
| 2 | -2030316549 |
| 3 | -1343995400 |
| 4 | 1634831332 |
| 5 | 1605119993 |
| 6 | 620147830 |
| 7 | 1413912647 |
| 8 | 1359785061 |
| 9 | 2065037431 |

**Option A - restore the migration file (preferred; touches no data).** The repo copy of a V1-V9 file
was edited. Restore it from the shared branch and re-verify:
```powershell
git checkout origin/main -- src/main/resources/db/migration
mvn test "-Dtest=LegacyMigrationChecksumTest"
```
Restart the app. If the test passes and the app starts, you are done.

**Option B - the database was built from an older/edited copy; the repo file is correct.** First prove the
schema equals the repo's schema. Build a reference database from the repo, then diff the schemas:
```powershell
docker exec careflow-postgres psql -U careflow -d postgres -c "CREATE DATABASE careflow_reference"
$env:SPRING_PROFILES_ACTIVE="dev"; $env:DB_URL="jdbc:postgresql://localhost:5432/careflow_reference"
mvn spring-boot:run          # wait for startup, then stop it (Ctrl+C)
Remove-Item Env:DB_URL
docker exec careflow-postgres sh -c "pg_dump -U careflow -d careflow --schema-only --no-owner | grep -v -E '^(--|\\\\|$)' | sort > /tmp/a.s; pg_dump -U careflow -d careflow_reference --schema-only --no-owner | grep -v -E '^(--|\\\\|$)' | sort > /tmp/b.s; diff /tmp/a.s /tmp/b.s && echo SCHEMAS-MATCH"
```
Only if it prints `SCHEMAS-MATCH`, align the recorded checksum (this is exactly what `flyway repair` does;
no table data is modified). Run it in a transaction, one row per mismatching version (example: version 4):
```sql
BEGIN;
UPDATE flyway_schema_history SET checksum = 1634831332 WHERE version = '4';
-- repeat for each mismatching version using the table above
SELECT version, checksum FROM flyway_schema_history WHERE version = '4';
COMMIT;
```
Restart the app. Drop the scratch DB afterwards: `DROP DATABASE careflow_reference;`

**Option C - schemas differ.** Do not edit V1-V9. Add `src/main/resources/db/schema/V10__reconcile_<what>.sql`
(idempotent: `ADD COLUMN IF NOT EXISTS`, `CREATE INDEX IF NOT EXISTS`, ...) that brings the database to the
repo schema, restart (Flyway applies it), then align the checksum as in Option B. Because `db/schema` is shared,
this migration must be safe on an already-correct database too (the parity test checks this).

**Option D - last resort: rebuild the schema, keep the data.** Use only if A-C cannot work.
```powershell
# 1. data-only dump WITHOUT Flyway's history table
docker exec careflow-postgres pg_dump -U careflow -d careflow -Fc --data-only --exclude-table=flyway_schema_history -f /tmp/data.dump
# 2. new database, built by Flyway from the repo (dev profile), then stop the app
docker exec careflow-postgres psql -U careflow -d postgres -c "CREATE DATABASE careflow_new"
$env:SPRING_PROFILES_ACTIVE="dev"; $env:DB_URL="jdbc:postgresql://localhost:5432/careflow_new"
mvn spring-boot:run
# 3. replace the freshly seeded rows with your data
docker exec careflow-postgres psql -U careflow -d careflow_new -c "TRUNCATE organizations, roles, users, user_roles, service_sites, assets, technicians, sla_policies, sla_holidays, reason_codes, work_orders, work_order_status_history CASCADE"
docker exec careflow-postgres pg_restore -U careflow -d careflow_new --data-only --disable-triggers --exit-on-error /tmp/data.dump
# 4. compare row counts with the old database, then point DB_URL at careflow_new
```
Keep `careflow-before-fix.dump` until you have verified the result. For non-local databases the same options
apply, but take the backup on the server, get a reviewer's approval before Option B's `UPDATE`, and never
run Option D against a live database.

### Non-local databases created from the legacy chain
`db/baseline` cannot adopt a database whose history contains the legacy V1-V9 (Flyway refuses, by design).
Keep such a database on its own chain with `SPRING_FLYWAY_LOCATIONS=classpath:db/migration,classpath:db/schema`
and plan a separate, backed-up cutover. Treat it as having once held known demo passwords: rotate secrets and
confirm no `@careflow.local` / `solstice.local` users remain.

