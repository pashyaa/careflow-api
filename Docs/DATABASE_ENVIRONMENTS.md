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
checksum disagrees with the migration file. Until the cause is understood and Step 0 (backup) is done, do not
run `docker compose down -v`, `flyway clean`, delete or edit rows in `flyway_schema_history`, add migrations to
"fix" the history, or set `validate-on-migrate: false`.

Removing the volume (`docker compose down -v`) is acceptable only when:
1. the database is **explicitly disposable** (nobody needs its data), or
2. it is a **deliberate reset after a verified backup** (Step 0).

**Step 0 - back up and verify the backup**
```powershell
docker exec careflow-postgres pg_dump -U careflow -d careflow -Fc -f /tmp/careflow-before-fix.dump
docker cp careflow-postgres:/tmp/careflow-before-fix.dump .\careflow-before-fix.dump
docker exec careflow-postgres pg_restore --list /tmp/careflow-before-fix.dump | Select-Object -First 5
```
The last command must list entries without errors. Keep the `.dump` file until the problem is closed.

**Step 1 - diagnose which migration differs**
```sql
SELECT installed_rank, version, description, checksum, success
FROM flyway_schema_history WHERE version IS NOT NULL ORDER BY installed_rank;
```
Expected checksums (Flyway checksums ignore line endings, so CRLF/LF is never the cause):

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

Note every version whose checksum differs, and find the commit that last changed that file:
```powershell
git log --oneline -- src/main/resources/db/migration
```

**Step 2 - restore the exact migration files that were originally applied, then validate**

Use the **exact release commit** the database was built from (a tag or full SHA; do not use a branch name,
which moves):
```powershell
git checkout <RELEASE_COMMIT_SHA> -- src/main/resources/db/migration
git diff --stat <RELEASE_COMMIT_SHA> -- src/main/resources/db/migration      # must print nothing
mvn test "-Dtest=LegacyMigrationChecksumTest"                                 # must pass
```
Then start the app with the `dev` profile. Flyway validates the history against the restored files; it must
start without a checksum error, and the Step 1 query must still show the expected checksums.

**Step 3 - if the files cannot be recovered, or validation still fails: STOP**

Do not repair the database yourself. In particular, do not update `flyway_schema_history`, do not add a
reconciling migration, and do not rebuild and re-import data. Instead:
1. Keep the volume and the Step 0 backup.
2. Share the Step 1 output and the `git log` result with the reviewer/owner.
3. Agree a recovery plan, and **test it on a copy first**, never on the original:
   ```powershell
   docker exec careflow-postgres psql -U careflow -d postgres -c "CREATE DATABASE careflow_copy"
   docker exec careflow-postgres pg_restore -U careflow -d careflow_copy --no-owner /tmp/careflow-before-fix.dump
   ```
   Point the app at `careflow_copy` (`DB_URL=jdbc:postgresql://localhost:5432/careflow_copy`), rehearse the
   agreed plan there, and apply it to the real database only after sign-off.

For non-local databases the same rules apply: back up on the server, restore files from the exact release
commit, and never change migration history or data without an agreed, rehearsed plan.

### Non-local databases created from the legacy chain
`db/baseline` cannot adopt a database whose history contains the legacy V1-V9 (Flyway refuses, by design).
Keep such a database on its own chain with `SPRING_FLYWAY_LOCATIONS=classpath:db/migration,classpath:db/schema`
and plan a separate, backed-up cutover. Treat it as having once held known demo passwords: rotate secrets and
confirm no `@careflow.local` / `solstice.local` users remain.

