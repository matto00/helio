# Changed files

- `scripts/dev-data.cjs` — entry: `exists` and `delete` for one recorded item
- `scripts/dev-data/target.cjs` — kinds, id rules and the `DATABASE_URL` rules (D1, D2)
- `scripts/dev-data/psql.cjs` — runs psql with an environment-only connection; fixed error text
- `scripts/dev-data/sql.cjs` — server guard, row count, the delete transaction
- `scripts/dev-data.selftest.mjs` — selftest entry
- `scripts/dev-data/selftest/harness.mjs` — throwaway cluster and the CLI calls
- `scripts/dev-data/selftest/seeds.mjs` — seed rows and database fingerprints
- `scripts/dev-data/selftest/graphs.mjs` — row graphs per kind
- `scripts/dev-data/selftest/cases-delete.mjs` — delete and refusal-to-cascade cases
- `scripts/dev-data/selftest/cases-setting.mjs` — database setting cases
- `scripts/dev-data/selftest/cases-refusals.mjs` — server, `exists`, id and environment cases
- `scripts/dev-data/selftest/cases-lookup.mjs` — a wrong kind or database is an error, not `absent`
- `concertino.config.json` — `devData.delete`, `devData.exists`, `timeoutSec`
- `package.json` — `selftest:dev-data`
- `.github/workflows/ci.yml` — runs the selftest in the `frontend` job
- `docs/dev-data-teardown.md` — how to record a row, what is refused, what is left behind
- `CLAUDE.md` — pointer to that doc
