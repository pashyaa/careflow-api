Dev/test-only fixtures. Loaded only by the `dev` and `test` profiles.
Repeatable migrations only (`R__*.sql`) and they must be idempotent (INSERT ... ON CONFLICT DO NOTHING).
Never place a file here that non-local environments need.
