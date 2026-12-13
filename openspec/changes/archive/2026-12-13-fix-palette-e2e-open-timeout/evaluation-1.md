## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD f0f82447c25fbefd81ca18a671063e37914f11ad against base f1d7f7a7a3029b16ba79f7c48dc12f412a598cdb
(resolve-review-base.sh). Diff: `e2e/hel2094-shared-pipelines-palette-recents.spec.ts` (+17/-3) plus change artifacts.

### Phase 1: Spec Review — PASS
Issues: none.

- AC1 (root cause before change, evidence recorded): root-cause.md + evidence/ci-trace-analysis.txt were committed in
  45962f66c, which does not touch the spec. The fix is in f0f82447c. Red before fix holds.
- I checked one attempt-1 trace myself (run 49136364511, artifact a16686790894, `test.trace`). The owner UI login plus
  `/dashboards` load runs from 0.43 s to 7.20 s, which matches the "~7 s" saving claim. Both `/pipelines` loads take
  2.6 s and 3.1 s, and the grantee `/` load takes 3.1 s. The grantee palette opens on press 2 (first press count 0).
  The owner `goto("/")` starts at 26.76 s and takes 2.07 s. Owner presses land at 28.85 s and 29.00 s, and the second
  press opens the palette: the `Fill "palette private"` at 29.68 s runs, and the clock ends at 30.01 s inside it. So
  the palette opened, and the budget ran out. That is H0, as root-cause.md concludes.
- I also checked the attempt-1 vs rerun `results.json` for all four runs. :76 is `timedOut` at 30.5-31.1 s on every
  attempt 1 and passes at 20.6-24.7 s on every rerun. Artifact selection is correct.
- AC2 (fix the cause, no timeouts or retries): the diff adds no timeout, retry or `test.slow()`. The test's own work
  shrinks: the owner-row check is split out, and the grantee test's owner registers over the API.
- AC3: I ran `--repeat-each=10 --workers=2` on the whole file: 60/60 green. The probe is red before the fix (see
  Phase 2).
- Assertions are kept (compared against f1d7f7a7a). Every grantee-test assertion is unchanged, including the
  "Palette private pipe" seed and its `/private/i` toHaveCount(0) check. The owner-row block is moved verbatim
  (goto `/`, openPalette, fill "palette private", visible, not "Shared"). The new test seeds that same private
  pipeline. The original assertion only ever looked at the never-shared private row, so seeding no shared pipelines
  for that owner loses no coverage.
- Tasks are all checked and match the implementation. Sibling `openPalette` specs are listed in root-cause.md with
  durations under load. Scope is confined to the one spec.
- CONSTRAINTS C1 and C2 are honoured. C1: measured under load, details below. C2: the red run was committed as .txt in
  45962f66c before the fix, and the lane DB was used. I used it too: start-servers.sh and every Playwright run had
  `DATABASE_URL=jdbc:postgresql://localhost:5432/helio_hel2118?user=$USER` set in the same command.

### Phase 2: Code Review — PASS
Issues: none blocking.

Gates (fresh, in WORKTREE_PATH; no frontend/** or backend/** files changed, so build, jest and sbt do not trigger):
- `npm run lint`: clean, 0 warnings. `npm run format:check`: clean. `npx tsc --noEmit -p e2e/tsconfig.json`: rc 0.
- Spec file in full, plain, `--repeat-each=10 --workers=2`: **60 passed (3.9 m)**. Grantee test 8.2-13.7 s,
  owner-row test 6.2-9.0 s.

Probe re-measured under load. The load is scratch `load.cjs`: N `nice -n 19` busy loops, exact PIDs, stopped by
`load.cjs stop`. None were left running.
- 9 loops (the executor's calibration): fixed split tests 20/20 pass. Grantee 12.8-24.7 s, owner-row 9.8-20.5 s. The
  UNFIXED test (detached worktree at f1d7f7a7a, same servers) also passed 10/10 at 21.1-26.5 s. At this moment,
  9 loops did not reproduce the failure, so the calibration depends on how busy the machine is (see suggestions).
- 11 loops: the UNFIXED test failed 10/10 at 29.7-30.8 s. Its trace shows document loads of 3.1-3.5 s, which is the
  same band as the failing CI trace (2.1-3.1 s). So this is the reproduced-load condition.
- Fixed tests under the same 11-loop load, 20 runs: owner-row 10/10 pass at 11.8-20.0 s. Grantee 9/10 pass at
  15.4-23.1 s. One grantee run timed out at 29.9 s, at the end of the batch. Its trace shows document loads of 5.8 s,
  6.8 s and 7.2 s, about 2-3x the CI failing leg. Load average had climbed to ~21: other lanes' unniced npm/node
  processes appeared in `top`.
- A second grantee-only 10x run at 11 loops plus that ambient load: 9/10 pass at 22.5-29.3 s, 1 timeout at 29.9 s.
  Document loads in that trace were 5.5 s, 8.8 s and 6.4 s, again about 2-3x CI's failing leg.
- Conclusion: at the load that reproduces CI's failure signature (doc loads ~3 s), the fixed grantee test runs
  15-19 s against 30 s, while the unfixed test runs 30 s+. The overrun is gone with about 11 s of headroom, so C1 is
  met. The test fails again only at a slowdown well beyond anything CI recorded.

The executor's stated reason for keeping `registerAndLogin` in the owner-row test is correct. `/` is the static
landing page, and its inline head script (`frontend/index.html:46`) redirects to the app only when
`localStorage["helio.signedIn"] === "1"`. Only the app's auth-status listener writes that hint
(`frontend/src/features/auth/state/signedInHint.ts`), so an API-only register sets the cookie but leaves `/` on the
landing page, where the palette is not mounted. The grantee test's owner never visits a page (it only seeds and
revokes over `page.request`, which shares the page context's cookie jar), so API registration is enough there. The
grantee's own `newGrantee` already uses the same pattern and goes to `/pipelines`, which does not depend on the hint.

Code quality: comments are clear, there is no dead code, and the `request` fixture is removed from the grantee test
where it became unused. The file is 226 lines, under the 400-line budget. No magic values.

### Phase 3: UI Review — N/A
No trigger paths changed (only `e2e/**` and `openspec/changes/**`). The e2e runs above exercised the palette
end-to-end against the lane servers anyway.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- The probe's calibration ("9 loops ≈ CI's failing leg") depends on load. During my run, 9 loops did not reproduce
  the failure and 11 did. A future reader re-running the probe should calibrate on doc-load time in the trace (CI's
  failing leg: ~2.5-3.1 s per navigation), not on a fixed loop count. root-cause.md could say so in one line.
- `unfixed-plain-and-under-load.txt` section C reports "2 of 4 time out" at 9 loops, and section B reports 6/10.
  These are separate runs; labelling them as such would avoid a reader seeing a contradiction.
- Design Decision 2's plain unfixed run used `-g` on the one test, not the full file. That is harmless (my full-file
  run covers the AC), but it is noted.
- Headroom is finite. The grantee test is still the long one (~15-19 s locally at the CI-failing load). If more steps
  are added to it, re-measure under load.

Cleanup: the load processes were stopped by exact PID (none remain), the detached `eval-unfixed` worktree was removed
(`git worktree list` shows none), the servers were stopped via stop-servers.sh (ports 7550/10457 are free), and the
worktree status is clean apart from this report.
