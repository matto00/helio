## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit 9e470e31e6cf7100f28cceae99d7ea1ac91a8b92 against merge base 187364658da9ffd1a4fd872da16bab0d70a5edeb.

### Phase 1: Spec Review — FAIL

Issues:

1. `release-nightly-gate`, "SHALL refuse to push or tag a commit unless the newest nightly result for exactly that commit is green": not met when the script is started outside the repository root (change request 1).
2. `nightly-browser-alerts`, "Only once ... no repair ticket is opened": can be broken by a run that starts while the list is being paged (change request 2).
3. `nightly-browser-alerts`, "says which of the two happened": wrong for a reply that was cut off (change request 3).
4. design.md D3 says the docs mention that a waiting manual start can be dropped. They don't (change request 4).

Checked and fine:

- **Pull request tests unchanged.** I listed the tests of 187364658 in a throwaway worktree and of this branch: 1769 `dev` tests each, the same files and titles. The committed `main-test-list.txt` has 22 more lines only because it also holds the prod-build project.
- **Wide copies.** I listed the tests of the commit before HEL-2299 (2087). Of its titles, 136 are in neither the pull request list nor the nightly list. All are in `nightly-cells.md` with a true reason, except three that need no row: two hel1685 titles and one hel2288 title that #1610 renamed and that still run on pull requests. No nightly title is new. 54 nightly titles are also pull request titles; those tests hold the other theme inside, and I read their loops in the diff.
- **Reported departures.** Accepted: the self-skipping cells stay untagged (a skip would fail the run), 431 dark never existed, the glass-nav contrast tests already run in both themes on pull requests, and `cellsWhere` is the same rule as `cells`.
- **C1-C4 hold.** Permissions are exactly `contents: read`; there is no product code in the diff.
- **Task 5.4** is open and marked as waiting for the pull request's own run. Not counted.

### Phase 2: Code Review — FAIL

**Gates.** The recorded script gates (`evidence/script-gates.txt`) ran before the e2e files were rewritten, so nothing covered the final code. I ran these on it through `gate-run.sh`, all exit 0: `selftest:nightly` (92 of 92), `lint`, `format:check`, `check:e2e-types`, `check:test-rules`, `check:openspec`, `check:e2e-user-cleanup`, `check:e2e-evidence-paths`, `check:e2e-guard-boot-wait`, `check:repo-integrity`, `check:dependabot`. No `frontend/` or `backend/` file changed, so no frontend build, frontend jest or sbt run.

**Nightly set.** I read the seven logs and ran the results guard on each JSON report. Legs 1-6 are green. Leg 7 failed on four hel2083 phone cells; they are green in `nightly-tinted-fixed` after c9892fc10. That fix sets the filter at 1280 and then narrows the window, and it changes no other file's test. No skipped test in any report.

**Workflow.** Checked for schedule, manual start and pull request against each result of an earlier job:

- `decide` failed: its output is empty, so the tests run.
- A leg that failed or hit its time limit (which ends as `cancelled`): `nightly-result` runs and is red. Real records agree: run 52175017244 has `e2e (5)` cancelled.
- Skipped night: `sweep` and `nightly-result` are skipped and listed as `skipped` by the API (seen on a real main run with skipped jobs), and `gather` and `tickets` still run.
- `gather` failed or wrote no file: `tickets` still opens the red-night ticket from `NIGHTLY_RESULT`.
- Re-run of failed jobs: the upload has `overwrite`, and the artifact of an earlier attempt can still be read.
- The key is in one step of one job, limited by ref and event, with only `scripts/nightly` on disk. The only values inside `run:` lines are the shard numbers.

Issues: change requests 1 to 3.

### Phase 3: UI Review — N/A

No product UI file changed. The browser tests were checked through the recorded runs above.

### Overall: FAIL

### Change Requests

1. **The release check is passed by accident from any folder below the root.** `scripts/release/require-nightly.mjs`, `isOlder`: `git ls-tree <sha> -- .github/workflows/e2e-slow.yml` reads the path relative to the current folder. Elsewhere it prints nothing, so the commit counts as "older than this check" and is let through. `cut-release.sh` never changes to the root, and its other commands work from any folder. Shown on this commit:

   ```
   from the root:            REFUSED: 9e470e31e... has no green nightly browser result     rc=1
   from scripts/release:     9e470e31e... is older than this check; no nightly result is needed   rc=0
   from frontend:            the same, rc=0
   ```

   Fix: make the lookup independent of the folder (for example `git ls-tree --full-tree`). Add a selftest case that runs the check, and `cut-release.sh`, from a subfolder on a commit without a green result and expects a refusal; show it red first. Also run one case with the real `.github/workflows/e2e-slow.yml` instead of the made-up two-line file: the "older" answer lets a release through and rests on the text pattern `^  nightly-result:\s*$`, so a harmless edit (a comment after the name) would switch the check off with every selftest green.

2. **One failure can be counted as two.** `scripts/nightly/flaky.mjs`, `findFlaky`: the run lists are read page by page. If a new CI run starts between two pages, the last run of one page comes back as the first of the next, and nothing removes the double. I reproduced it with a fake client: one real event gave a finding whose two links are the same run, which would open a repair ticket. Fix: keep each run id once before counting, with a selftest case.

3. **A cut-off reply is reported as a refusal.** `scripts/nightly/linear.mjs`, `send` and `failure`: when Linear answers 200 but the body is lost (cut off, or the 10 s limit ends while reading), the code says "Linear refused the request (HTTP 200)", does not look the write up and does not try again. Reproduced: one call, that message. Nothing is doubled later, because the next start finds the marker, but the message is false and the lost-answer rule doesn't cover this case. Fix: treat a 200 without readable JSON as "could not be reached" with a retry, which makes a write look itself up first. Add a selftest case.

4. **Docs: a waiting manual start can be dropped.** design.md D3 promises this in the docs. GitHub keeps one waiting run per group, so a manual start before a release can be cancelled by a later start. Add one sentence to `docs/nightly-browser-checks.md` ("When it runs and when it skips"): what happens, and that the release check then refuses until a run is started again.

### Non-blocking Suggestions

- `tickets.mjs` `redNight`: without a readable `red.json` the night's mark is today's date, not the date the run was created. A run that crosses midnight UTC, or a re-run on a later day, can then get a second comment. Rare.
- A refused or missing key is noticed only on a night with something to report. One small read on every scheduled start would show it earlier.
- A second red run on the same UTC day adds nothing, also when the first ticket was already closed. This follows the spec's "one comment per night"; one sentence in the docs would help.
- Cost section: say that a release usually needs one more manual run (about 40 runner minutes), since `main` moves often. The estimate is otherwise plain, marked as an estimate, and agrees with the reports (251 tests, 38 minutes of test time).
- `scripts/nightly-selftest/mutations.mjs` is 402 lines, at the limit. Put new mutations in a second file.
- `evidence/script-gates.txt` describes an older version of the code. Replace it or say which commit it is from.
