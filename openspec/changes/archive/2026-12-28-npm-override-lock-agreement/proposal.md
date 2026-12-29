## Why

The first weekly npm bundle (#1615) cannot install, and neither can any later one. The root `package.json` overrides `brace-expansion` under `minimatch@3.1.5` to `^2.1.4`, but the root lock file holds 1.1.22, so the override never took effect. `npm ci` hides this on main and reports it on the PR (cause in `design.md`).

## What Changes

- Remove the root override `minimatch@3.1.5` -> `brace-expansion ^2.1.4`. The locked 1.1.22 is patched for every published advisory (the highest fix in the 1.x line is 1.1.21). No lock file changes and no package changes version.
- Add `check:npm-lock`: it fails when one of the three lock files does not satisfy its `package.json`, overrides included. With a self-test; both run in the CI `frontend` job.
- `docs/dependency-management.md`: how to make an override take effect in an existing lock file, and what to do when the check fails.

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

- `root-dependency-audit`: a lock file that does not follow an override fails CI.

## Impact

`package.json`, `scripts/check-npm-lock*.mjs`, `.github/workflows/ci.yml`, `docs/dependency-management.md`. No application code, dependency, hook or Dependabot configuration change.
