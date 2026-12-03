## Why

54 tracked files under `scripts/` and `e2e/` are over CONTRIBUTING.md's ~400-line limit (`wc -l`, at both 7b07fac3d
and base 7ac718671): 9 under `scripts/` and 45 under `e2e/` (including `e2e/support/`). The parent epic clears that
backlog area by area; this is wave 2. Two of the nine `scripts/` files are prod-captured JSON data fixtures (see
design D1), so 52 source files are split.

## What Changes

- Split the 7 over-limit `scripts/` source files (`check-no-credential-in-agent-surface.mjs` and its selftest,
  `check-schema-drift.mjs`, `check-openspec-hygiene.selftest.mjs`, `e2e-shard.mjs` and its selftest,
  `check-dependabot-groups.mjs`) into cohesive sibling modules. Each entry file keeps its path, CLI, output and exit
  codes, and its export list (re-exports), so `package.json`, `.husky/pre-commit`, CI and every importer are
  unchanged.
- Split the 7 over-limit `e2e/support/` modules (`state-surface-contrast-guard.ts`, `hel1583-glass-nav.ts`,
  `modalScrollExtent.ts`, `hel1582Phone.ts`, `hel1733-draft-outputs-shapes.ts`, `hel1684-draft-structural.ts`,
  `focusPresenceProbe.ts`) and 2 support selftests (`userCleanup.selftest.mjs`, `stateContrast.selftest.mjs`), keeping
  each original path as the import surface.
- Split the 36 over-limit e2e spec files by scenario group into `<stem>-<part>.spec.ts` files (original file
  removed), every test title, describe chain, `test.use`, hook, configure call, timeout and body moved verbatim.
- Regenerate `e2e/shard-weights.tsv` from CI artifacts with `scripts/e2e-shard.mjs weights --list` so the 8 CI legs
  stay balanced; record leg timings from the PR's CI.
- Every tracked file under `scripts/` and `e2e/` other than the two JSON data fixtures ends at or under 400 lines.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. Structure-only refactor: no requirement changes, so `.openspec.yaml` sets `skip_specs: true`.

## Impact

- Code: `scripts/**`, `e2e/**`, `e2e/shard-weights.tsv`, and working references to moved spec paths (e.g. the
  `package.json` `e2e:*` path filters, comments naming a removed spec file). No product code, schema, migration, CD or
  release workflow change.
- Test inventory: identical multiset of Playwright `--list` title paths per project, before and after.
- Script behaviour: identical CLI, stdout/stderr and exit codes; selftests still kill their mutants.

## Non-goals

- No behaviour change, no flake fix, no bug fix (a bug found is raised as follow-up triage).
- No edit to `e2e/support/db.cjs` (not over the limit; safety-critical).
- No change to the shard algorithm, leg count, workers or job timeout.
- Not closing or trimming HEL-1849 or any other split ticket (listed in an escalation for the driver).
