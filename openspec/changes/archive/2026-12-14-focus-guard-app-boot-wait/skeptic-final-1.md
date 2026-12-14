## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 6a81fc58c68a1c92695ec0c61add411024bbc36e. The diff base was resolved live with
resolve-review-base.sh: ac5ad0d1bd5c546188b194da60dcbf9ce9b51b4b.

### What I verified (with evidence)

- **Spawn-cwd guard:** `assert-cwd.sh` returned READY on branch task/focus-guard-boot-wait/HEL-2124.
- **Diff scope** (`git diff ac5ad0d1b...HEAD --stat`): the code changes are ci.yml (+2), .husky/pre-commit (+2),
  package.json (+2), e2e/focus-presence-guard.spec.ts (+5/-3), and two new files:
  scripts/check-e2e-guard-boot-wait.mjs (149 lines) and its .selftest.mjs (108 lines). The rest is openspec artifacts.
  No contrast-guard code changed.
- **AC1, focus-presence-guard loads pages through `gotoAndAwaitAppBoot`:** all three plain `page.goto` calls in the
  per-view body now call the helper: line 169 (`/dashboards` after the cookie handoff), line 271 (`/dashboards` before
  the theme write), and line 277 (`route`, the navigation right before the `data-theme` assertion at 278). The import
  comes from `./support/appBootWait`. The file is 399 lines, so it stays under the ~400-line limit.
- **AC2, a static check that is red by mutation and does not flag the helper.** All results below are from fresh runs.
  - `npm run check:e2e-guard-boot-wait` printed `clean (26 guard files, 6 data-theme waits scanned)` and exited 0.
    By grep, the guard files contain six real data-theme waits: fp:278, overlays-chrome:46 and :131, hel2111:37,
    routes.ts:42 and narrow.ts:125. That count matches the check's.
  - `npm run check:e2e-guard-boot-wait:selftest`: all 16 cases PASS, exit 0.
  - I ran my own mutations against a scratch copy of e2e/, using the `targetRoot` argument:
    - M1: fp line 277 changed back to `page.goto(route)`. Red: `focus-presence-guard.spec.ts:278 ... plain goto at line 277`, rc=1.
    - M2: the base version of the fp spec (ac5ad0d1b). Red at :276 / goto :275, rc=1.
    - M3: overlays-chrome:45 helper changed to `page.goto`. Red at :46, rc=1.
    - M4: routes.ts:42 given `{ timeout: 15000 }`. Red as "explicit fixed timeout", rc=1.
    - M5: a new `e2e/new-guard.spec.ts` with `reload` then `waitForFunction(... dataset.theme ...)`. Red at :4, rc=1.
    - The unmutated copy is clean, rc=0.
  - The helper is not flagged. `e2e/support/appBootWait.ts` has no "guard" in its path, and it is also in the
    `EXEMPT` set. The selftest's green case feeds the real file content under its real path.
  - Wiring: `.husky/pre-commit` and ci.yml's frontend job both run the check and its selftest.
    `npm run check:precommit-ci-parity` printed OK, and both scripts appear in its hook list and its ci-complete list.
- **AC3, both guard specs green with no runtime growth.** Servers ran on the lane via start-servers.sh with
  DATABASE_URL=helio_hel2124 in the same command, and assert-phase printed PASS servers. All runs used 2 workers and nice -n 19.
  - focus-presence-guard, HEAD: 12 passed in every run.
  - Base ac5ad0d1b, from a detached scratch worktree against the same servers: 12 passed in every run.
  - The first block of runs was sequential, not interleaved: AFTER 98 (cold Vite), 74, 73 s, then BEFORE 69, 65, 65 s.
    That apparent +8 s gap was not stable, so I re-ran with the two versions interleaved: AFTER 66 / 72 / 66 s
    (median 66) and BEFORE 74 / 67 / 71 s (median 71). The load average was about 8.4 because other lanes were running.
    The difference falls inside the noise and is not growth. The evaluator's 62 → 63 s figure is consistent with that.
    I rely on my interleaved measurement, not on theirs.
  - Contrast guard on HEAD: two batches of 22 and 24 passed (46 total, rc=0). These specs and their support code are
    unchanged in the diff, so their runtime cannot grow from this change.
- **Hygiene:** prettier --check, eslint --max-warnings 0 (spec + both scripts), check:e2e-types and check:openspec all
  pass. The new files are well under 400 lines.
- **Debugging law:** this is not a bug fix, so it does not apply. The red-first evidence for the check is
  evidence-check-red.txt, and I reproduced it independently as M2.
- **UI judgment:** no frontend/ changes, so this step was skipped.
- **Cleanup:** servers stopped with stop-servers.sh (`STOPPED ports=7556,10463`, ports free). The scratch worktree was
  removed and the scratch mutation dir deleted.

### Verdict: CONFIRM

### Non-blocking notes
- The check judges only the navigation nearest to each wait. A plain `goto` earlier in a flow, followed by the helper,
  is accepted (this is by design). The documented blind spot remains: a data-theme wait wrapped in a support file whose
  path lacks "guard".
- The evaluator's runtime evidence (62 → 63 s, spread 0) shows a consistent +1 s and does not interleave the two
  versions. My interleaved runs show no growth, so the finding does not change.
