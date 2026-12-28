# Changed files

## Self-tests, CI wiring and commit hook (tasks 1.1 script part, 4.x, 5.x)

- `.github/workflows/ci.yml` — sbt hang selftest moved to `backend-compile` behind the needed-script; two new selftests in the frontend job
- `.husky/pre-commit` — report-only early exit after the four always-run checks
- `package.json` — `selftest:ci-sbt-selftest-needed`, `selftest:precommit-scope`
- `scripts/precommit-scope.mjs`, `scripts/precommit-scope.selftest.mjs` — new: what does this commit change
- `scripts/ci-sbt-selftest-needed.mjs`, `scripts/ci-sbt-selftest-needed.selftest.mjs` — new: may a PR skip the sbt selftest
- `scripts/check-ci-backend-selftest-leg.mjs`, `.selftest.mjs` — guard the new wiring instead of "last leg"; parsed YAML
- `scripts/check-precommit-ci-parity.mjs`, `.selftest.mjs` — two rules for the early exit
- `scripts/check-no-credential-in-agent-surface.selftest.mjs`, `-selftest/{harness,hel996-cases}.mjs` — forced-skip run runs no case
- `scripts/check-no-credential-in-agent-surface-selftest/{hel956,hel993,hel846}-cases.mjs` — eight duplicate baseline scans removed
- `scripts/dev-data/psql.cjs` — own timer, cleared on `error` and `close`
- `scripts/dev-data/selftest/{cases-refusals,harness}.mjs` — a missing psql ends the process within 10 s
- `CONTRIBUTING.md`, `MISTAKES.md` — report-only commits and where the sbt selftest runs
