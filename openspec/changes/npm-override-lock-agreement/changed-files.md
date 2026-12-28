- `package.json` — removed the `minimatch@3.1.5` -> `brace-expansion` override; added `check:npm-lock` and its self-test
- `scripts/check-npm-lock.mjs` — new check: `npm ls --package-lock-only` in the three npm directories
- `scripts/check-npm-lock.selftest.mjs` — new self-test on tiny fixtures in a temporary directory
- `.github/workflows/ci.yml` — runs both in the `frontend` job
- `docs/dependency-management.md` — how to apply an override, what the "does not satisfy" error means, the new check

No lock file changed.

Root cause (failing layer: root `package.json` against the root lock file): the override never took effect in the
lock file. Probe: `npm run check:npm-lock` with the override in place (`evidence/red-main.txt`), and `npm ci` on
#1615's trees with and without it (`evidence/bundle-install.txt`).

Evidence: `red-main.txt`, `red-selftest-no-include-dev.txt` (self-test with `--include=dev` temporarily removed),
`red-selftest-npm-config.txt` (self-test before `--depth=Infinity` and `--no-link` were added), `green.txt`,
`bundle-install.txt`, `audit.txt`.
