## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `32e938d3010c1115662283196e564b9a049ce62f` against base `cad3fc26e91f2ab10de97668e14259095c016872`
(resolved live). New since cycle 1: 32e938d30, which changes the e2e specs only. `git diff 3f40ebfcb HEAD -- frontend`
is empty, so the product code is the same code cycle 1 reviewed and mutation-checked.

### Phase 1: Spec Review — PASS
- CR1 (cycle 1) is resolved.
  - `letRouterSettle` is gone from `e2e/support/hel2185-picker-url.ts`, together with its 4 call sites and 2 imports.
    `grep letRouterSettle e2e` finds no matches.
  - The Back paths for the chip row, the bare redirect, and tab close now run with no wait before Back, so they
    exercise the popstate fix.
- CR2 is resolved. The phone title-sheet test (`e2e/hel2185-picker-url-picks.spec.ts:71-73`) now reloads on B, asserts
  that B is shown at `/dashboards/<B>`, and then presses Back to A. This matches task 1.2 and AC5.
- Everything else from cycle 1 still holds: AC1-AC5, the enumeration, the HEL-1209 refine bar, and C1-C3.

### Phase 2: Code Review — PASS
I re-ran these fresh in WORKTREE_PATH:
- `npm run lint` exits 1, with the same 24 errors as cycle 1. All of them are in the gitignored
  `scripts/concertino/**/*.cjs` (CON-313); none are in tracked files.
- `eslint --max-warnings=0` on every changed .ts/.tsx file: exit 0.
- format:check, typecheck, check:e2e-types, check:openspec, check:spec-structure, check:e2e-user-cleanup,
  check:e2e-guard-boot-wait, check:e2e-evidence-paths, check:tokens, check:api-url-guard and check:repo-integrity all
  exit 0.
- `npm test`: 134 suites / 1382 tests and 1335 suites / 13419 tests, all passing.
- `npm --prefix frontend run build`: pass.

Skipped hook (CON-185): 32e938d30 was committed with `-n` and gives CON-313 as the reason in its message. That
brings the branch to five `-n` commits, each disclosed. The PR body must list all of them.

The executor's claim checks out. `green-no-wait-e2e-output.json` parses to stats of 51 expected, 0 unexpected and
0 flaky, with 51 results that all passed.

Issues: none.

### Phase 3: UI Review — PASS
- I started the servers with start-servers.sh and `DATABASE_URL` set to the lane DB `helio_hel2185` in the same
  command.
- `hel2185-picker-url-{picks,lifecycle,fast-back}` with `--repeat-each=2` on 2 workers: 34/34 passed, 0 flaky, with
  no wait before any Back. Raw output:
  `/home/matt/Development/helio/.concertino/runs/HEL-2185/evidence/.concertino/scratch/HEL-2185/eval2-e2e-hel2185.json`.
- The e2e teardown deleted all 34 throwaway users by exact id. Afterwards I found 0 `hel2185%` users in the lane DB.
- I created no manual eval user this cycle. The servers are stopped (stop-servers.sh).
- The manual UI checks from cycle 1 still stand, because no product code has changed since then.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- These cycle 1 suggestions still apply:
  - Use `encodeURIComponent` in `resourceNavigation.ts:71-72` for consistency.
  - Add a comment explaining why the first-run e2e asserts history state rather than refine-bar visibility.
- PR body: list the five `-n` commits, C3, and the `app/AppRoutes.tsx` touch (for the HEL-2186 lane).
- The sheet test now reloads before Back, so an immediate Back after a sheet pick is not exercised in e2e. The
  list-pick fast-Back spec and the jest witness cover that mechanism, which the sheet pick shares.
