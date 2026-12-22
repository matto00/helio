## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: 6225963f7e3cb37d069fc080862f1cdb32fde747 (merge of origin/main 8f571f2f1 into f0b3ca860).
Diff base resolved live with resolve-review-base.sh (main/origin): 8f571f2f19cf5dfc1eec15ca76f9208d272f84fc.

### What I verified (with evidence)

- **Spawn cwd:** assert-cwd.sh printed `READY ambient=... branch=bug/google-sheets-return-e2e/HEL-2233`.
- **The diff (`git diff 8f571f2f1...HEAD`):** code changes are limited to `e2e/support/hel514Sheets.ts` (+25: `ROUND_TRIP_BOUND_MS`, `connectAndReturn`), `e2e/hel514-google-sheets-connector-list.spec.ts` (three call sites) and `e2e/hel514-google-sheets-return.spec.ts` (one call site). The rest is openspec artifacts. Nothing under `frontend/` or `backend/` changed, so `useOAuthReturn.ts` is untouched. `git diff --stat f0b3ca860 6225963f7` shows the merge from main brings only CI, backend and openspec files from HEL-2210. No e2e, frontend or playwright.config change came in, so the evaluator's cycle-2 review of f0b3ca860 still covers the code under test.
- **The racy mechanism, read in the source:** playwright-core 1.55.1 (the version pinned in package-lock.json), `lib/client/frame.js:161-165`. `waitForURL` returns `waitForLoadState(...)` at once when the current URL already matches. The old `click(); waitForURL(/\/sources/)` ran while the page was still on `/sources`, so the wait did nothing.
- **Root cause H1, re-derived from the raw CI trace.** I ran the lane's read-only parser `an.cjs` myself on the CI trace `ci/r1/tr/rep6-...-2cfc7-...` (run 51084778537, connector-list :20 desktop):
  - 13.686 click.
  - 13.816 `Wait for load state "load"`. This is the no-op `waitForURL`, and it ran BEFORE `POST /oauth/start` answered at 13.838.
  - 13.820 the 5 s `expect("Google Sheets is connected.")` starts.
  - 13.852 `/home?googleSheets=connected` document 200.
  - 17.798 `/api/auth/me`.
  - 18.312 status GET.
  - The expect window closes at about 18.834.
  - The end-state `error-context.md` shows `paragraph: Google Sheets is connected.` and the return toast. The product reached the right state, just after the window closed.

  The in-trace baseline: `Frame.goto /login` 2740 ms, `/sources` 3723 ms and 3246 ms. The round trip's document-to-first-API gap is 3.95 s, which is comparable. The product is not slow.
- **The :59 trace (`...-0efe6-...`) has the same signature:** the no-op wait at 14.189 comes before `/oauth/start` at 14.223, the 5029 ms alert expect expires, and `/api/connectors` 500 arrives only at 18.706.
- **Phone timeline:** the second round trip's click is at 44.637 and the no-op "Wait for load state" is at 44.793. The same line is a real wait in one iteration and a no-op in another. The race is confirmed.
- **No new race in `connectAndReturn` (hel514Sheets.ts:85-94):**
  - `landed` is created in its own statement before the click expression. `waitForURL` checks the current URL synchronously at entry: `/sources` does not match `/\?googleSheets=connected/`, so it goes to `waitForNavigation`.
  - The consent URL (`...auth?state=stub`) cannot match that regex. The stubbed 302 commits `/home?googleSheets=connected`, which does match.
  - After commit, the old document is gone. The `/\/sources/` wait therefore cannot resolve on the pre-click URL (`/home?...` does not contain `/sources`), and the dialog check cannot see the pre-navigation dialog.
  - `Promise.all` observes both promises. That rules out an unhandled rejection.
  - Each of the three waits is bounded at 20 s. The worst case is 60 s, inside the 120/180 s test timeouts.
  - The assertions that follow still use the default 5 s, but they now start after the cold load. In the CI trace the status GET came 0.5 s after the first API call.
- **The C1 bound is justified, and the fix is not a disguised timeout increase.** The fix changes WHAT is waited on: the navigation commit instead of a no-op. The 5 s assertion window no longer has to cover a full cold page load. The 20 s bound is a navigation-sized bound. It is derived from the measured trip (about 4.6-5.1 s on CI, about 4x headroom), stated in the code comment and root-cause.md, and it is not the test timeout. No `retries`, skips or config timeout changes.
- **Red/green evidence:**
  - Commit order: red first. 509d899db holds the red mutation run, the CI timelines and the 136-green unmutated run. The fix is a4ee079af.
  - `red-mutation-run.txt` (runner output with ANSI codes, verbatim): 6 failed (connector-list :20/:59 and return :23, desktop and phone, each at a 5000 ms `toBeVisible`) and 5 passed.
  - `green-mutation-run.txt`: 11 passed with the same mutation and the fix.
  - `green-fixed-51.txt` and `green-fixed-51-cycle2.txt`: 51 passed each.
  - It never failed locally unmutated: 136 passed, and 33 passed under CPU load. This is disclosed honestly. The CI traces carry the cause and the mutation only supports it, as the design said.
- **My own fresh run on the final HEAD 6225963f7:**
  - Setup: lane servers started via start-servers.sh with the lane DB `helio_hel2233` (DATABASE_URL in the same command), and `assert-phase.sh servers` PASS.
  - Command: all three hel514 spec files, `--workers=2 --repeat-each=2`.
  - Result: **34 passed (3.7m), 0 failed**. The runner saved the output whole to `/home/matt/Development/helio/.concertino/scratch/HEL-2233/skeptic-final-e2e.txt`.
  - Cleanup: servers stopped with stop-servers.sh (`STOPPED ports=7665,10572`), and both ports are free.
- **File lengths:** helper 121, connector-list 168, return 182 lines. All are under 400.
- **UI review:** N/A. No `frontend/**` change, so DESIGN.md does not apply.

### Acceptance criteria

1. **"The root cause is found with a red reproduction":** MET. The H1 race is probe-confirmed from the CI traces, which I re-parsed myself. The local red is a committed mutation run, and the CI runs are the unmutated red. H2, H3 and H4 are refuted with evidence: no 429s and no non-2xx statuses on the auth, oauth and connectors routes, the product reaches the right state in the end-state snapshot, and there is no time input.
2. **"Passes on several CI runs in a row, desktop and phone":** NOT YET EVIDENCED. This is task 5.1, three consecutive green CI runs labelled PROOF. It happens after this gate in Delivery, as the orchestrator instructed. I note it here and do not require it. The local runs support it: 34/34 at HEAD, and 51/51 twice before the merge.

### Verdict: CONFIRM

### Non-blocking notes

- `root-cause.md:43` says return :23 "loops over two themes and then runs a third round trip". `THEMES` is `["light","dark"]` (hel2034-spacing.ts:11), and the trip at 44.64 in the phone timeline is the dark iteration's Connect (timeline line 286). It is the second round trip, not a third. The "good read" leg uses `openSheetsForm` and makes no round trip. This is a wording error only; the analysis holds. Fix it if root-cause.md is touched again.
- `hel514Sheets.ts:74` has a 154-character comment line (the evaluator's note too).
- Delivery: the PR body must carry the #1554 line ranges (task 5.2): helper lines 71-94, connector-list import line 8 and call sites 44/82/141, return import line 11 and call site 48 (replacing old :44-47), and useOAuthReturn.ts untouched. If any of the three proof runs shows a hel514 failure, the count resets (D4).
