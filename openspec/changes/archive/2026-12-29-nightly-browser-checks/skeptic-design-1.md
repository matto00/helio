## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed on 187364658da9ffd1a4fd872da16bab0d70a5edeb plus the uncommitted change folder. `prior-reports.sh`: count=0.

### What I verified (with evidence)

Holds:
- Schedule delays: the run lists of `e2e-slow.yml` and `cache-janitor.yml` match the stated pattern (weekly 19:50, 20:50, 23:51 UTC and 07:42 next day; janitor three runs a day, first at 05:39-06:20).
- 449 `ci.yml` runs since 14 December, 116 with more than one attempt (design: 448 and 116).
- Annotations of a finished browser job answer without a login (one entry, "Process completed with exit code 1."), so 9 named ones plus that one fit GitHub's 10.
- CI's e2e legs run Playwright with inherited output and no `--reporter` flag (`scripts/e2e-shard/commands.mjs:91`), so a reporter added in `playwright.config.ts` works there. `retries` is 0.
- HEL-2294 reuse never applies to attempt 2 (`decide.mjs` r2), and reused jobs are `skipped`, not `success`, so reuse cannot create a false "failed, then passed".
- Secret isolation: one job, guarded by ref and event, no test code, findings passed as a file, no `pull_request_target`, no permission growth. Sound for a public repository.
- "Skipped night never counts": the result is read from the `nightly-result` job of a run of that commit. A skipped job is no result. Sound.
- `cut-release.sh`: the call before the `DRY_RUN` exit fits the script; the target is always `origin/main`.
- The removed requirement's name matches the main spec.

Does not hold:
- **The record reads.** I ran D6's own read for all 116 rerun runs with `gh api` (`runs/<id>/jobs?filter=all&per_page=100`). It takes 7 to 10 s per run. 16 of the 116 answered HTTP 502 on the first try, after about 10.5 s. Run 51319534677 (108 jobs) failed 5 times out of 5. Same runs, other shapes: `per_page=30` 1.4 to 1.7 s, `attempts/1/jobs` 1.2 to 1.4 s, both also for 51319534677.
- `scripts/ci-main-reuse/github.mjs` gives up a request after 10 s, retries three times, and stops the whole client after 100 s (`budgetMs = 100000`).
- 90 failed browser jobs in the 100 rerun runs I could read, so more than 90 annotation requests a night. The anonymous limit is 60 an hour.
- `hel1749`: the archived ledger removed 22 titles per theme. The fragment test and the geometry test now run light only.

### Stated selection criterion

"one browser result per commit" is implied, but no criterion for choosing between approaches is stated as such. For single choices the artifacts give: "Prefer a design without it if one is as good" is the driver's; the design says "Why not the leg reports of old runs: downloading them would need `actions: read`." Overall: none stated.

### Verdict: REFUTE

The structure is right. Three points would make it miss the ticket; each has a small fix.

### Change Requests

1. **BLOCKING. `gather` cannot finish with the reads as designed (D4, D6).** With `filter=all` and the reused client's defaults it runs out of its 100 s budget after about 15 of 116 runs, and large runs answer 502 every time. D6 then makes `gather` fail, so every night is red there and no repair ticket is ever opened. The cost line counts requests only. Smallest fix, in D6:
   - read each attempt with `runs/<id>/attempts/<n>/jobs` (or `per_page=30` with paging), not `filter=all&per_page=100`;
   - give this client its own time budget, a small fixed concurrency (for example 4), and a `timeout-minutes` on the job that is above that budget; restate requests and minutes;
   - require the PR proof (D10.3) to read annotations of real failed jobs with `access: token`. The client silently falls back to anonymous on a 403, and 60 an hour is not enough. If it says `anonymous`, stop and ask (C2).

2. **BLOCKING. A red night can end without a ticket (D3.5, D7).** The red-night finding shares a job with about 350 reads of old records. D3 says "if `gather` failed after writing findings, they are still used", but never says that the red-night part is written first, nor what `tickets` does when there is no file. Two cases lose the ticket:
   - `gather` stops before writing. Fix: write the red-night finding first and upload it with `if: always()`. If the file is missing or unreadable and `nightly-result` is `failure`, `tickets` still opens or updates the ticket with the run link and "the details could not be read".
   - Linear is down on a red night and `main` does not move. "Nothing tries again until the next night" is then wrong: the next night is skipped by rule (a), has no red result of its own, and nobody is told. Fix: on a skipped night, `gather` takes the commit's existing red result as the finding, with that run's night mark. The mark already prevents a second comment, and the spare 07:37 run becomes the retry four hours later.
   Add a selftest case for each.

3. **BLOCKING (small). D1 leaves out `hel1749` for a reason that is not true for the theme.** "One test now walks all widths" explains the widths. The dark copies of the fragment test and the geometry test were removed as a second theme, and nothing runs them. D1's own rule says such copies come back even where a theme probably cannot matter. Fix: `cells(["light"], ["dark"])` on those two tests. Leave out only the per-width page loads.

### Non-blocking notes

- The 375 C8 sweep's file was removed. If it returns with `test.skip`, `--list` on a pull request gains a title and breaks C3. Register it only in the nightly run (`cells([], [...])`) in an existing file, and state this for any cell with no usual copy.
- `cells` with a single-entry list may no longer look like a loop to `check:test-rules`. Keep the `// sweep:` reason anyway, as D2 says.
- D3 "nightly runs queue behind each other": GitHub keeps one waiting run per concurrency group and cancels an older waiting one. A manual run for a release can be cancelled that way. The check refuses correctly; write it in the docs.
- D8 lets a commit without a `nightly-result` job through. Renaming that job later would switch the release check off silently. Let the workflow structure selftest pin the job name to the constant in `results.mjs`.
- D8: say that the override also works when GitHub cannot be read, and which answer wins when a commit has a green result and a newer run still in progress.
- D7 matches an open ticket by the exact test title. Compare the cleaned form on both sides (backticks and brackets are removed from ours), and ignore very short titles, or a repair ticket may be doubled or never opened.
- D7: look for the night mark with a filter on the comment body, not in the first page of comments.
- D10.4: the reports of 14 December expire about now (14 days). Download them first.
- Optional, for the owner: a GitHub environment limited to `main` would hold the key more tightly than a repository secret. The design correctly says that today's exposure is no worse than for the other secrets.
