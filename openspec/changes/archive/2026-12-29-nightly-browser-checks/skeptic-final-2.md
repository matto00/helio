## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed commit 34b9f5dcecc1bde3bb4836134e6196d877dfaa2e against live base 8df6157373df95fc73d27b2be2c6d0ee8d440e57 (the merge base; `main` has since moved to 960eaee00, a dependency bump that overlaps in `package.json` only).

### What I verified (with evidence)

New files of mine are in `/home/matt/Development/helio/.concertino/runs/HEL-2306/evidence/`, named `skeptic-final-2-*`.

- **The blocking finding of round 1 is fixed.** The round 1 probe now gives a second ticket when the first is closed, one comment when it is open, and nothing on the skipped night after it. The deleted-ticket note is fixed in the code too, with a selftest case and a mutation (I read those; the probe's empty output there does not show it by itself).
- **Red night, skipped night, Linear down, over random weeks.** `skeptic-final-2-timeline.mjs` runs 150 made-up weeks (2127 starts, 877 red, 705 skipped, 450 with Linear down) through the real `decide`, `gather` and ticket step against the fake servers.
  - Result: 0 violations. Every red run is recorded by its link, or falls under the rule "one comment per date" (66 times), or the job failed loudly. No run was filed twice, and 58 runs missed while Linear was down were filed later.
  - The same script on the code before the fix reports 227 violations, so it can fail.
- **Counting and skipping on real GitHub records.** `skeptic-final-2-live.mjs` ran the change's own `findFlaky`, `nightlyRuns` and `decide` over live data, read-only. All shapes were accepted: 385 runs, 100 of them rerun, 223 job lists, 85 annotation reads. No finding, as expected, because no annotation of ours exists before the merge. A schedule on today's `main` would test. See the note on time.
- **Release check, real commits.** This commit: refused, exit 1, with the commit, the command and the override. `origin/main`: passes as "older than this check". Override: prints what was skipped and the reason, exit 0.
- **Ticket step alone.** In a folder with only `scripts/nightly`, without a key: a red night exits 1 with "LINEAR_CI_API_KEY is not set"; a green one exits 0.
- **Workflow.** Read in full, `actionlint` clean. A failed `decide` runs the tests. A skipped `nightly-result` gives no result. `gather` and `tickets` still run after a red or skipped night. The key is in one step of one job, limited by ref and event. The selftest needs neither git history nor a browser, so it fits the `frontend` job's shallow checkout.
- **Browser tests.** I read the `e2e/` diff without white space. Every reduced loop holds its usual cell on pull requests and the other cells at night, no assertion changed, and `nightly-cells.md` accounts for each ledger row. The saved local reports hold all 251 nightly tests green (the four that failed first are green in `tinted-fixed.json`). No new permanent browser test was added.
- **Recorded gates, logs read** (code of 5613d1a32; only a report was added after it): `selftest:nightly` 107 of 107, mutations 77 of 77 red, `lint`, `format:check`, `check:openspec` and `check:test-rules` exit 0. `gate-run.sh check` answers REUSE for the selftest.
- **UI.** No product UI file changed.
- **Open by plan, not counted:** task 5.4, and the proof that the job token reads annotations. Both must be done before the merge.

### Verdict: CONFIRM

No blocking finding.

### Non-blocking notes

1. **The time limit for counting fail-then-pass tests is tight. Fix it together with task 5.4.** `scripts/nightly/gather.mjs` gives the `flaky` step 300 s. The same reads took 253 s and 184 s from this desktop (through `gh`, whose own start costs only a small part), for 223 job lists. Recent 14-day windows held up to 266 lists (`skeptic-final-2-window.txt`), which at those two rates is about 220 to 300 s. Past the limit, `gather` goes red and that night opens no repair ticket. This would hit the busiest fortnights, when repairs matter most.
   - Why it doesn't block: the red-night ticket and the release check don't depend on this step, it fails visibly, and the events stay countable for 14 days. GitHub's own runner may also be faster.
   - Smallest fix: `300000` to `600000` for the `flaky` mode, `timeout-minutes: 15` to `20` on `gather` (and its selftest line), and the sentences that say 8, 5 and 15 minutes in the code comment and design D3 and D4. Read the duration of the "Tests that failed and then passed" step in the PR's own run. Above about 150 s this fix is needed before the merge.
2. **A third red run on one UTC date is not written down while the ticket is open.** The spec and docs say so, and somebody has been told by then. The names of its tests are only in the run.
3. **After the merge, with the planted failure:** re-run the `tickets` job once and check that it says "this run is already recorded" (also in evaluation 4). This is the only proof that Linear keeps the `Run:` line readable.
4. **Read in the PR's own run before the merge:** `access: token` in both `gather` lines with annotation reads above 0, and the leg times. Then set `HOW_LONG` in `require-nightly.mjs` and the cost table from them.
