# Design

## Facts this rests on (checked 2026-12-28, main 187364658)

- A job token with only `contents: read` reads run and job records of this public repository (HEL-2294's probe prints
  `access: token`). Check-run annotations answer 200 without a login. Job logs (403) and artifact files of other runs (401) do not.
- GitHub starts schedules here hours late and drops some: the weekly `17 10 * * 1` started between 19:50 and 23:51 UTC (once
  21 h late); the janitor's 00:17 slot starts around 05:40-06:20 UTC, its 06:17 slot around 13:00, and one of its four slots a day is missing.
- `gh run rerun` keeps the run id and adds an attempt; `runs/<id>/jobs?filter=all` lists the jobs of every attempt.
- 116 of 448 `ci.yml` runs since 14 December have more than one attempt.
- `e2e-slow.yml` runs on a pull request that edits it, so this change's own PR runs the full nightly set once.

## D1. Which copies come back

A test cell is nightly when HEL-2299 removed it from pull requests as a second theme or an extra size, and the check it holds still
exists. Source: `openspec/changes/archive/2026-12-28-leaner-browser-tests/ledger.md` and commit cc598434d.

Comes back: every row of "One theme" (both groups); dialog scroll at 375 light, 390 both, 1280 dark; the 390px cells of
hel2029 render, scrolled and pinned, of hel2083 readability, plates and cross-filter plate; the dark Home load matrix and the dark
copies of the four hel1665 checks; the dark passes of the hel1582 motion and "N fields" tests; the 375 C8 sweep and the dark pass of the 375 MAXIMAL sweep.
Already nightly: 390 and 768 MAXIMAL, 768 C8.

Does not come back, with the reason in the evidence file: tests that only took pictures; Home widths 605-613 (they guard a
sentence that is gone); the per-width page loads of hel1749 (one test now walks all widths; its dark theme comes back on the fragment
test and the geometry test); the hel2103 presets and the "panel-list error plate" (replaced by
stronger cells); six copies that always skipped themselves on `main` before HEL-2299 (dashboard-dialogs at 375 light and 390 both, three hel1759 phone light tests): they never ran, and a skipped test makes the
guard fail, so they are not registered. Every other removed copy comes back, also where its assertions probably cannot see a theme: the owner asked for the copies, not for a new
judgement of each. `nightly-cells.md` in this change lists every ledger row as "nightly" or "not, because".

## D2. How a test knows it is nightly

`e2e/support/nightly.ts`:

    export const NIGHTLY = process.env.HELIO_E2E_SLOW === "1";
    /** The cells of this run: `usual` on a pull request, `wide` in the nightly run. */
    export const cells = <T>(usual: readonly T[], wide: readonly T[]) => (NIGHTLY ? wide : usual);

- A reduced loop becomes `for (const theme of cells(["light"], ["dark"]))`. In the nightly run it holds only the extra cells,
  because CI on `main` already ran the usual ones on the same files.
- Each test or `describe` with such a loop, and each gated sweep, carries the tag `@nightly`. The nightly run is
  `HELIO_E2E_SLOW=1 npx playwright test --grep @nightly --shard=<i>/<n>`; no list of files is kept by hand.
- A cell with no usual copy on pull requests (the 375 C8 sweep) is registered with `cells([], [...])` in an existing file, never with `test.skip`: a skipped test would change the pull
  request's list.
- A sweep that is not in `cells` form (390/768 MAXIMAL, 768 C8) keeps its `test.skip` gate and both themes.
- A test that compares two cells with each other must not lose one: check each loop before changing it.
- Requests per user stay under 120 a minute: a loop holds as many cells as before or fewer.
- Proof that pull requests are unchanged: `npx playwright test --list --reporter=json` without the variable gives the same files
  and titles (as a multiset) as on `main`.
- The existing guard (`check-e2e-slow-results.mjs`) keeps failing a job in which a test was skipped or none ran. It is run on each local leg's report too.
- `check:test-rules` applies: loops keep or get a `// sweep:` reason. The check itself is not changed.

## D3. The workflow

`e2e-slow.yml` keeps its file name, so it can be started by hand today and its history stays. Jobs:

1. `decide` (contents: read). Output `run`. Pull request or manual start: `true`. Schedule: `scripts/nightly/decide.mjs` answers `false` only when another nightly run
   (its own run id is left out) for this commit is still running or has a result, green or red. The clock plays no part (driver ruling). Any error or doubt: `true`. The reason goes to the log and the run summary. On a
   pull request or manual start it also prints the answer a schedule would get. A selftest case has the asking run in the list and must answer `true`.
2. `sweep`, matrix of `n` legs, `fail-fast: false`, `if: !cancelled() && needs.decide.outputs.run != 'false'`. Setup is today's. The leg count comes from measurement: 3 unless the slowest
   leg would pass 20 minutes. Timeout 30 minutes. Measured (run 52526080763, 2026-12-29): 3 legs, 16.6, 11.3 and 9.5 minutes; about 42 runner minutes with the small jobs.
3. `nightly-result`, same condition: red unless every leg succeeded. **This job's conclusion is the nightly result of the commit.** On a skipped night it is skipped, so nothing can read a
   result from it. The selftest pins the job's name to the constant in `results.mjs`: a rename would switch the release check off (D8).
4. `gather` (contents: read, no key), after `nightly-result`, `if: !cancelled()`, timeout 20 minutes (measured 4.4). Two steps, each writing its own file; the upload is `if: always()`.
   - `red.json` first: the red run to report, or "none". That is this run when it is red. On a skipped night it is the newest red run of the same commit, if that is the commit's result. So a ticket that
     could not be filed because Linear was down is filed by the spare start or the next night, although `main` did not move. The failed tests come from the annotations of that run's `sweep` jobs (D5).
   - `flaky.json` second (D6).
   On a pull request both steps run and only print. That proves before the merge that the token reads runs, jobs and annotations: the summary line must say `access: token` for annotations of real
   failed jobs. If it says `anonymous`, stop and ask (C2): 60 anonymous requests an hour are not enough.
5. `tickets`, `if: !cancelled() && github.ref == 'refs/heads/main' && (schedule or workflow_dispatch)`: the only job with `LINEAR_CI_API_KEY`, passed as `env` to one step. It checks out
   `scripts/nightly` only, installs nothing, reads the two files and calls Linear. If `red.json` is missing or unreadable and `nightly-result` is `failure`, the red-night ticket is still opened or
   updated, with the run link and "the details could not be read". A missing `flaky.json` means no repair tickets that night and a red `gather`.

Permissions: `contents: read` at the top, none per job. Schedules: `37 3 * * *` and `37 7 * * *` (UTC). With the usual delay the
first starts around 09:00-10:00 UTC, 1 to 2 am Pacific; the second is a spare for a dropped first one and skips unless `main` moved in between. `concurrency` stays per ref without cancelling, so nightly runs queue behind each other and never touch `ci.yml` runs. GitHub keeps one waiting
run per group: a manual start that waits can be dropped by a later start. The docs say so; the release check then refuses, which is right.
No expression ever holds a test name, a title or a commit text; those travel in files.

Details for the parts that first run after the merge:
- `tickets` has only `scripts/nightly` on disk, so its modules import nothing outside that folder and nothing that does. The end-to-end proof (task 5.1) runs from a temporary folder with only `scripts/nightly` in it.
- Its artifact download has `continue-on-error: true`, or a missing file would stop the fallback above. The structure selftest checks that.
- A leg that hits its time limit ends as `cancelled`: every leg that is not `success` and names no test is listed as "stopped without naming a test".

## D4. Reading results: `scripts/nightly/results.mjs`

One module answers "what is the nightly result of a run" for `decide`, `gather` and the release script. For a run it takes the latest
attempt's job `nightly-result`: `success` is green, `failure` is red, anything else is no result (`running` if the run has not finished). Only runs of
`e2e-slow.yml` on `main` with event `schedule` or `workflow_dispatch` count. The newest finished result of a commit wins, also over a newer run that is still going. Old weekly runs have no such job and count
for nothing.

The GitHub client is the existing `scripts/ci-main-reuse/github.mjs` (GET only, bounded retries, an anonymous retry on 403),
with its own limits passed in: 20 s a request, a budget for each step (3 minutes for the first, 10 for the second, together under the job's limit), 4 requests at a time.

## D5. Failed test names as annotations

`e2e/support/failedTestsReporter.ts`, added to the CI reporters in `playwright.config.ts`. At the end of a run with failures it prints one workflow command:
`::error title=helio-e2e-failed::{"failed":<count>,"tests":[{"file":...,"title":...}, ...]}`, escaped. GitHub cuts a message at 4,096 characters, so names are added while the whole stays
under 3,500, each title cut at 300; `failed` always holds the true count. It prints nothing when no test failed or when tests are only listed. It holds names only, no error text. This is the only
change to a pull request's browser jobs: which tests run does not change. Why not the leg reports of old runs: downloading them would need `actions: read`.

## D6. Counting tests that fail and then pass: `scripts/nightly/flaky.mjs`

- Runs: `ci.yml` and `e2e-slow.yml` runs created in the last 14 days with more than one attempt, from this repository's own
  branches (forks are left out: they could write any annotation).
- Jobs are read per attempt (`runs/<id>/attempts/<n>/jobs`, about 1.3 s). `filter=all` with 100 per page takes 7-10 s and answers 502 on large runs (measured by the design reviewer).
- Event: a browser job (`e2e (n)`, `e2e-prod-build`, `sweep (n)`) failed in one attempt and a job with the same name succeeded in a later attempt. Every test its
  annotations name gets one event per run, however many attempts. The commit is the same because a rerun keeps it.
- Two or more events: a repair finding, with the runs.
- A job with more than 8 failed tests broke as a whole: it is counted and shown in the summary, but gives no event. The same goes for a job that failed without a name (time limit, setup).
- Too many results to page (GitHub returns 1,000), an unknown shape or an unreadable record: `gather` fails and says which.
- Cost, measured (run 52526080763): 387 runs, 100 of them rerun, 223 job lists and 85 annotation reads, 245 s at 4 at a time, against a token limit of 1,000 an hour.
- Checked against December without starting a run: the same function replayed over the reports of the failed attempts since 14 December (downloaded with a normal login,
  outside the repository), compared with the list of known flaky tests.

## D7. Linear: `scripts/nightly/linear.mjs` and `tickets.mjs`

GraphQL over `fetch`. The endpoint is `https://api.linear.app/graphql`; only the selftest passes another one, as a function argument, so no environment
variable can send the key elsewhere. Team `HEL`, labels `Bug` and `Follow-up`, project `Helio — Platform Readiness`, priority 3 (Medium), all
looked up by name. No parent. Before creating, the code asserts that the label list does not hold `parked`.
A missing label or project does not stop the ticket: it is created without it and the job then fails, naming what was missing.

**Titles.** The marker is made from the file and the full title path (`describe` titles included). The search in tickets people wrote uses the test's own title. The log names the ticket that made a finding be left out.

**Markers.** Each ticket ends with one plain word that finds it again: `helio-nightly-red`, or `helio-flaky-<first 12 hex of sha256(file + title)>`. "Open" means a
state type other than completed, canceled or duplicate.

**Red night.** A red run counts as already filed only by its own run link. With no open ticket, one is created, also on the same date. An open ticket gets at most one comment per UTC date.
The run link is the `Run:` line of a ticket or a comment, open or closed (looked up with a filter on the text, then matched exactly: a longer run number is another run). A run that re-runs its failed jobs
keeps its link. The date is the night's mark `helio-night-<UTC date the red run was created>`, looked for in the open ticket's comments only. A lost create or comment is looked up by the run link too.
Text: failed tests (the names the annotations hold, then "and N more"), jobs that failed without naming a test, the run link, the last green commit and the commits since (newest 40, then "and N more"), a compare link.
No green night on record: say so and list none. A red night on a commit that a rerun later turns green is left as it is: a person closes the ticket.

**Repeated failures.** For each finding: an open ticket with the marker, or an open ticket (not the red-night one) whose title or description holds the test title (both cleaned the same way, titles under 15 characters
ignored), means nothing to do.
Otherwise, if a closed ticket with the marker exists (archived ones included), only events after its close count. Still two or more: create. At most 3 repair
tickets a night, most events first; the log names the rest, which come up again the next night. The text gives the test, the runs with their commits,
and: "The repair must name the cause. A longer wait or a retry without a cause is not a repair. The test keeps running on pull requests until then."

**Untrusted text.** Titles and commit subjects lose control characters, backticks and markdown brackets, are cut at 200 characters, and are put in code
spans, so no mention or link is made from them. They reach Linear as GraphQL variables.

**When Linear fails.** Each request: 10 s limit, 3 attempts on a network error, 429 or 5xx. 400, 401 and 403 are not retried: "Linear refused the key" or "Linear refused the
request". A create whose answer got lost is not sent again blindly: the marker is looked up first. The job then fails with one line and nothing else. The browser result is a
separate job, so a green night stays green for the release check, and a red one is red anyway. The next start, or a manual "re-run failed jobs", tries again.
Reply bodies, headers and the key are never printed; an error message holds the HTTP status and, at most, Linear's error code.

## D8. The release script

`cut-release.sh` calls `node scripts/release/require-nightly.mjs "$TARGET"` after printing the plan and before the `DRY_RUN` exit and the prompt. It reads
through `gh api` (the script needs `gh` already) with the module from D4.
- `git show <commit>:.github/workflows/e2e-slow.yml` has no `nightly-result` job: the commit is older than this check. Say so and go on. This is what keeps an
  earlier release branch cuttable. If the file cannot be read for another reason, refuse.
- Green: print the run link, go on. Running: say so with the link, refuse. Red: name the run, refuse. None or only skipped: refuse.
- Refusal text: the commit, the reason, `gh workflow run e2e-slow.yml --ref main`, about how long (from the measurement), "a merge before you release needs a new run", and the override.
- Override: `SKIP_NIGHTLY_CHECK="<reason>"`. Not blank. Prints "SKIPPED: nightly browser checks for <commit>. Reason: ...". The check still runs first, so the text says what is missing. It also works when GitHub cannot be read.
- The `gh api` calls have a time limit and a `step` line, like the script's other network calls. The notes file is removed when the script refuses.
- `DRY_RUN=1` prints the plan, then this answer, and exits 1 when the release would be refused.

## D9. Tests

No new browser test (rule 1: all of this is script logic). `npm run selftest:nightly` (`scripts/nightly.selftest.mjs` plus case files) with node
built-ins and a local fake Linear and fake GitHub on port 0; it runs in `ci.yml`'s `frontend` job, not in the hook. It covers the scenarios of the three specs. Each rule of
`decide`, counting, dedupe, sanitising, key handling and the release check has a case that goes red without it. The workflow's structure is checked there
too: the secret's name appears in one job only, that job's `if` limits ref and event, its steps run nothing from `e2e/`, no `pull_request_target`, permissions are exactly `contents: read`, and no
expression in a `run:` block holds an untrusted value. The reporter has a test that runs Playwright on a planted failing spec outside `e2e/`.

## D10. Proof before the merge

1. The whole nightly set runs green locally (2 workers, in legs), and the PR's own run does it on GitHub, which gives the measured minutes for `docs/nightly-browser-checks.md`.
2. Planted failure, locally: one wide cell made to fail, its real report goes through `gather`'s code and the ticket step against the fake Linear: ticket, then comment, then nothing on a repeat.
3. `gather` runs on the PR with the real token.
4. Counting replayed over December (D6).
5. Release script: `DRY_RUN=1` on real `main` passes with "older than this check" (its workflow has no `nightly-result` job until the merge), and on this branch's commit it refuses; green, red, skipped, running, override and older-commit answers with recorded data.

## After the merge

These cannot be shown before: the first scheduled night and the first skipped night; the first real ticket (one planted failure the owner agrees to); the release script
accepting a real green result; a repair ticket from real annotations, which exist only from the merge on.

## Documentation

`docs/nightly-browser-checks.md` (what runs, skip rule, tickets, key and its Linear scopes: Read, Create issues, Create comments on the team; what happens when Linear fails; cost; two
limits: a red night whose ticket failed is lost if `main` moves and the next night is green, until someone re-runs the failed job; and a red night turned green by a separate manual start isn't counted as fail-then-pass), `docs/secrets-inventory.md`,
`e2e/README.md` "Slow lane", `CONTRIBUTING.md` (the "isn't built yet" note), `.claude/commands/release.md`, `infra/README.md` if it describes the script's checks, `docs/README.md`.

## Risks

- A nightly run finds real faults in wide copies that nobody has run since 28 December. Found locally first. A product fault is reported, not fixed here.
- The schedule may be late or dropped. The release check does not depend on it: a run can be started by hand.
- `main` moves about ten times a day, so a release usually needs one manual run and no merge meanwhile. That is the owner's rule ("the exact commit").
- Anyone who can push a branch can change a workflow and use a repository secret. True for every secret here today; not made worse.
