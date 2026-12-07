## Why

HEL-1857 and HEL-1858 each merged a `V153__` Flyway migration. Each PR's CI was green on a merge ref that did not
hold the other's file, and once both landed Flyway refused to start (`Found more than one migration with version
153`), turning every backend and e2e job on main red until HEL-1991 renamed one to V154. No check looks at migration
versions at all; the only protection is a manual `git ls-tree origin/main` step in the lane brief.

## What Changes

- New `scripts/check-migration-versions.mjs`: fails when two Flyway versioned migrations in a tree share a version
  (Flyway-equal, e.g. `V153` and `V0153`), naming every clashing file and the next free version. Scans the working
  tree by default; `--ref <git-ref>` scans a committed tree (so a later auditor-side check can run it against the PR
  merged with current main without a checkout).
- New `scripts/check-migration-versions.selftest.mjs`: reproduces the V153 case red, plus controls and edge cases.
- Both wired as `npm run check:migration-versions[:selftest]` steps in the `frontend` CI job, which `ci-complete`
  (the required check) already needs.
- design.md states the merge-time gap honestly (owner ruling 2026-12-06, option `tree-check-only`).

## Capabilities

### New Capabilities

- `migration-version-guard`: CI check that a tree holds no two Flyway versioned migrations with the same version.

### Modified Capabilities

(none)

## Impact

`scripts/`, `package.json` scripts, `.github/workflows/ci.yml` (`frontend` job). No backend, frontend, schema or
migration change. No `.husky/**` change.

## Non-goals

- Closing the two-open-PRs race for human merges: that needs "require branches to be up to date" or a merge queue,
  and the owner ruled against a settings change (design.md D4).
- Changing the concertino auditor: tracked as CON-287 (auditor re-runs project pre-merge guards against the PR merged
  with current main before `gh pr merge`).
- Any repo setting, ruleset or branch-protection change.
