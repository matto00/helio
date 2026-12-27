# HEL-2294: CI: skip the full run on main when the merged code is identical to what the PR tested

## Description

Owner decision, 2026-12-27. A CI run uses about 360 runner minutes, and every merge runs it twice: on the PR and again on
main. In all nine merges HEL-2263 checked, main's tree was identical to the tree the PR had tested. A push to main should
reuse the PR's result when the code is identical and the proof is trustworthy; in every other case it runs everything.
Nothing else: no migration, no change to which tests exist. (HEL-2062 is a different idea: it reuses local gate evidence.)

## Acceptance criteria

- A push to main skips the test jobs when its git tree hash equals the tree a successful PR run tested. Any difference,
  missing record or doubt runs everything.
- The proof comes from GitHub's own run records, not from something a PR can write.
- `ci-complete` still reports on main and says that it reused a result, with a link to the run.
- Releases still work: `scripts/release/` and the deploy workflows find a green result for the commit they ship.
- Jobs on main that do more than test, such as filling caches or uploading timing data, still run.
- Each rule has a test that fails without it.

## Context

HEL-2263 (6 backend legs, 17 e2e legs) also edits ci.yml and lands first. Priority Medium. Origin: HEL-2263 follow-up.
