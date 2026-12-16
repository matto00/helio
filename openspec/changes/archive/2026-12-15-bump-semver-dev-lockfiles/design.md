## Context

Lockfile-only dependency patch; see proposal.md. Parent ranges read from both lockfiles on b564d1517:

| Lockfile | semver entry | Now | Parent range(s) | Target |
| --- | --- | --- | --- | --- |
| both | `node_modules/semver` | 6.3.1 | `^6.3.1` (every parent) | 6.3.2 |
| both | `audit-ci` nested | 7.8.5 | `^7.0.0` | 7.8.6 |
| both | `istanbul-lib-instrument` nested | 7.7.4 | `^7.5.4` | 7.8.6 |
| both | `jest-snapshot` nested | 7.7.4 | `^7.7.2` | 7.8.6 |
| both | `make-dir` nested | 7.7.4 | `^7.5.3` | 7.8.6 |
| root | `ts-jest` nested | 7.7.4 | `^7.7.3` | 7.8.6 |
| frontend | `ts-jest` nested | 7.7.4 | `^7.7.4` | 7.8.6 |
| root | `@typescript-eslint/typescript-estree` nested | 7.7.4 | `^7.7.3` | 7.8.6 |
| frontend | `sharp` nested | 7.8.5 | `^7.8.5` | 7.8.6 |

Root: 7 entries. Frontend: 7 entries. `helio-mcp`: 0.

## Goals / Non-Goals

**Goals:** clear the advisory with the smallest lockfile diff. **Non-Goals:** see proposal.md.

## Decisions

1. **`npm update semver --package-lock-only --ignore-scripts`, run at the root and in `frontend/`.** A planning probe
   on copies of the four files gave exactly the 7 + 7 entries above, three lines each (`version`, `resolved`,
   `integrity`), `package.json` untouched. `npm audit fix` is rejected because it may move other packages, and an
   override is rejected because no parent pins an affected version.
2. **Proof of scope is a full name+version comparison** of every `packages` entry in both lockfiles against the base
   commit, not a reading of the diff. The only allowed differences are the 14 entries above; anything else is a stop.
3. **Registry check:** `resolved` and `integrity` for 6.3.2 and 7.8.6 must equal `npm view semver@<v> dist`. Both were
   published 2026-11-02, past the two-week age rule used in HEL-1910.

## Risks / Trade-offs

- [semver 7.7.4 -> 7.8.6 crosses minor versions used by lint and jest tooling] -> lint, typecheck, frontend build and
  both jest suites run on a clean `npm ci`; CI runs the e2e and remaining jobs.
- [another advisory appears during the run] -> report it; do not widen this change.

There is no UI change, so there is no browser or visual check.
