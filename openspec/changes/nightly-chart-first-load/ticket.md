# HEL-2335: Nightly browser checks are failing

## Description

The nightly browser checks failed. Run: https://github.com/matto00/helio/actions/runs/52738142905 (main `abf61b1fd`)

Failed tests:

- `support/hel1573-motion-primitives.ts` `HEL-1573 primitives under Motion = full, dark theme`
- `support/hel1573-motion-primitives.ts` `HEL-1573 primitives under Motion = subtle, dark theme`

No green night on record, so no commits are listed.

## HEL-2336: Browser test fails and then passes: keyboard: Enter on the focused button refreshes once and announces Refreshing then Refreshed

This browser test failed and then passed on a rerun of the same commit, more than once in 14 days.

Test: `hel1681-refresh-control.spec.ts` `HEL-1681 refresh button at 375 › keyboard: Enter on the focused button refreshes
once and announces Refreshing then Refreshed`

- https://github.com/matto00/helio/actions/runs/52664716500 at `ed2e672f`, job `e2e (15)`
- https://github.com/matto00/helio/actions/runs/52706114036 at `06bc49cb`, job `e2e (15)`

The repair must name the cause. A longer wait or a retry without a cause is not a repair. The test keeps running on pull
requests until then.

## Done when

- The cause of the two HEL-2335 failures is named, with a probe that shows it, and removed.
- It is shown whether HEL-2333 (`2f0bcba75`) already repaired HEL-2336: the failure forced on the old code, and the same
  forcing passing on main. If so, no change is made for it.
- Other nightly copies with the HEL-2335 cause are found and covered.
- The affected nightly copies pass locally, several times, and under load.

### Added while the run was under way (driver ruling, 2026-12-30)

- The root jest suite collects every one of its test files in a worktree whose path holds `frontend/`, `backend/`, `docs/` or
  `e2e/` (the branch naming rule puts these there), and the same files as before in the main checkout. Red before, green after.
- Only the ignore patterns of `jest.config.cjs` change, in their own commit, named in the PR text.
- The hook steps, check scripts and other configs are searched once for the same fault. A hit that blocks the hook and is as small
  goes into this PR; anything bigger is reported.
- The PR says which commits used `-n`, and why.

## Must not

- No longer timeout, retry or skipped test without a named cause.
- No product text change. A product change a user can see is a question for the owner.
- Not touched: `.github/workflows/ci.yml`, `.github/workflows/e2e-slow.yml`, `scripts/e2e-shard.mjs`, `scripts/nightly/`,
  `e2e/areas.tsv` (HEL-2334).
