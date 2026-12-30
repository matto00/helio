## Skeptic Report — final gate (round 0, skeptic-final-1.md)

Reviewed `ef3e16b6b1e7648ebd476af0a59f13d9b201b2fd` against base `3cdbbe15c` (resolved live, still main).
My own runs are in `/home/matt/Development/helio/.concertino/runs/HEL-2335/evidence/skeptic-final/`.

### What I verified (with evidence)

**HEL-2335, cause and repair**

- The nightly log (run 52738142905) shows the full/dark failure at `hel1573-motion-primitives.ts:66`: the 5 s default on
  `.chart-panel__canvas canvas`, "element(s) not found". Subtle/dark is the only other failure in the log.
- My own forcing, in dark, with other delays than the executor's (rows 3 s, chart code 7 s), on this commit (`2335.txt`):
  the old wait failed at 5007 ms; `waitForChartCanvas` passed after 7761 ms. The chart then renders correctly (`dark-new.png`).
- The helper matches the product code. `ChartRenderer.tsx` mounts `.chart-panel__canvas` in the same commit as the `Suspense`
  fallback, so step 2 can't pass before the code is wanted. The canvas limit is still the default 5 s. No retry, no skipped test.
- The four nightly dark cells of the failing file pass at normal speed (`night-dark.txt`, 4 passed). The saved one-core table shows
  data plus code taking more than 5 s in several passing tests, for example 6151 ms in `a-dark-2`, where the old wait would fail.
- Siblings: I listed the nightly run myself (251 tests, 48 files) and searched each file for a canvas wait. The table in
  design D2 holds: `openBoard` waits 30 s, `hel2083-image-tinted-rows:118` runs after it, `hel1444` reads through `evaluate`, and
  `hel1398` measures the wrapper. None is missed.

**HEL-2336, "already repaired by HEL-2333, no change": the proof holds**

- Both CI runs are on commits without `2f0bcba75` (`git merge-base --is-ancestor`).
- The first-attempt results saved from CI show two different symptoms: run 52664716500 got 0 of 3 requests at line 172; run
  52706114036 lost focus at line 178. The probe produces exactly these two, one per moment at which the text arrives.
- I isolated the cause. On this commit the probe passed 6 of 6 (`2336-head.txt`). With only the three `key="refresh"` removed from
  the served `DashboardRefreshLine.tsx`, and nothing else of HEL-2333 undone, it failed 6 of 6 with the same two symptoms
  (`2336-nokey.txt`). So the key is what repairs it.
- The real test passed 10 of 10 (375 and 430 px, `1681.txt`). HEL-2333 also left jest tests that hold the button's identity and
  focus for owner and viewer.
- HEL-2336 can be closed with no change.

**Added part, `jest.config.cjs`**

- Only three ignore patterns and the comment beside them change, in their own commit `6c669d65b`.
- `jest --listTests` here gives 144 files, exactly the tracked test files outside root `frontend/`, `e2e/` and `openspec/` (my own
  `git ls-files` comparison: no difference). The old config's red (0 matches, exit 1) and the four-path lists are saved.
- The hook-step search is recorded. The two steps that exit 2 also do so under a neutral path, because packages are missing there.

**Gates and limits**

- `test` log for this commit: root 144 suites / 1451 tests, frontend 1470 / 14686, exit 0. `lint` and `format` logs: exit 0.
  Spot check: `SPOT-CHECK PASS lint`.
- No forbidden file is touched and there is no product change. `85a680341` states its `-n` and the reason in its message.
- No product UI changed, so there is no design judgment beyond the dark dashboard, which looks right.
- Servers stopped, both ports free. My probes ran from scratch; the worktree has no leftover from them. Playwright's teardown
  deletes the throwaway users in the lane database by recorded id.

### Verdict: CONFIRM

### Non-blocking notes

- When the chart's code fails outright (request aborted) instead of hanging, the helper fails at step 3, "the canvas is drawn", not at
  step 2 (`2335.txt`, third test). It still fails, but the name points at drawing. Design D1's "a chunk that never comes fails with
  its own name" is true only for a request that hangs.
- The one-core failure `a-dark-2` (all 5 stagger records `inferred`) has another cause, before the chart wait. It could turn a very
  slow night red. Name it in the PR text.
- The PR text must still name the `jest.config.cjs` change and say that `85a680341` used `-n`, and why.
- `evaluation-2.md` and this report are not committed yet.
