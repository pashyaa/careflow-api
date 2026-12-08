# Database environments and migrations (CFP-01)

| Profile | Flyway locations | Data |
|---|---|---|
| `dev` (default), `test` | `db/migration` (V1-V9, frozen) + `db/schema` (V10+) + `db/fixtures` (`R__` only) | Demo tenants, users, work orders |
| `non-local` (and any unknown profile) | `db/baseline` (V9 clean) + `db/schema` (V10+) | Schema + roles + reason codes only |

## Rules
- Never edit or add files in `db/migration` (a unit test pins the V1-V9 checksums).
- New schema changes go in `db/schema` as `V10__...sql`, `V11__...sql`, and apply to every environment.
- New demo data goes in `db/fixtures` as idempotent `R__*.sql`, dev/test only.
- Required reference data may be inserted by `db/schema`; demo records may not (a unit test enforces it).
- `db/baseline` is a one-off: do not edit it except to correct a divergence caught by the parity test.

## Upgrading an existing dev database
No action required. The legacy chain, versions and checksums are unchanged, and the new locations are empty.
Verify:
```sql
SELECT version, checksum FROM flyway_schema_history WHERE version IS NOT NULL ORDER BY installed_rank;
-- 1 699132311 | 2 -2030316549 | 3 -1343995400 | 4 1634831332 | 5 1605119993
-- 6 620147830 | 7 1413912647 | 8 1359785061 | 9 2065037431
```
If any value differs, stop: that database was built from edited migrations. Recreate it:
`docker compose down -v && docker compose up -d`.

## Non-local databases
- New environments: start with `SPRING_PROFILES_ACTIVE=non-local` and the variables in `.env.example`.
- A non-local database created earlier from the legacy chain (then cleaned by `NonLocalDemoDataCleanup`)
  cannot be adopted by the baseline (V9 differs; Flyway refuses). Either recreate it empty (preferred), or
  pin it to the legacy chain once with `SPRING_FLYWAY_LOCATIONS=classpath:db/migration,classpath:db/schema`
  and plan a separate cutover. Treat any such database as having once held known demo passwords: rotate
  secrets and confirm no `@careflow.local` / `solstice.local` users remain.