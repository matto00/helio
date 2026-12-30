## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit: `aeac51d7c2c21110bd1f75ffa9af74dff0115d3c`, base `6d65d76c953970936f6f061c8db75a6f64c62273`.

With the workflow as it stands, I found no way for `ci-complete` or the release gate to turn green when a selected job did
not succeed. (Suggestion 1 names an edit that would open one; that gap is older than this change.) The FAIL is for four
small, named items: one file over the size limit, one test that does not test what it says, and two places where the docs
are wrong or incomplete.

### Phase 1: Spec Review — PASS

Issues: none that block.

- Every ticket criterion that can be met before a push is met. Left open as agreed: the `CLAUDE.md` edit (waits for the
  owner), the real Playwright check of a chosen part, the two-week numbers, and anything that needs a run on GitHub.
- The owner's four answers are in the code: full suite on nights with changes, edited browser tests plus their area,
  Prettier and OpenSpec on `docs/`, and `.claude/**` counting as frontend and backend.
- `openspec validate --strict`: valid. No standing constraints are listed in `workflow-state.md`.
- Task 2.4 is ticked, but its rename case does not prove the old name (change request 2).
- `claude-md-proposed.md`: true, short and complete.

### Phase 2: Code Review — FAIL

Issues: change requests 1 to 4.

**Gates.** Run by me on this commit: `lint` and `format` through `run-gate.sh` (green), `selftest:ci-select` 175/175,
`selftest:ci-main-reuse` 239/239, `selftest:nightly` 136/136, `check:e2e-shard:selftest` 36,
`check:ci-complete-needs:selftest`, `check:ci-sbt-guard` and its selftest, `check:precommit-ci-parity` (all green). Also
green, during question 4: 23 of the `frontend` job's npm steps. Cited from `evidence/final/`: root jest (1448 passed) and
the remaining checks. No `frontend/**` or `backend/**` file changed, so the frontend and backend suites were not run.

**Breaking the code on purpose.** 58 temporary edits, one at a time, each undone by the same script; the tree was clean
afterwards. Output:
`/home/matt/Development/helio/.concertino/runs/HEL-2334/evidence/.concertino/scratch/HEL-2334/eval/mutate.txt`.
47 turned a selftest red. The 11 that stayed green:

- 1 is a test that does not test its subject: change request 2.
- 3 are harmless, because another rule covers the same fault: the reader's name check alone (the real-path check still
  refuses), the branch filter in R11 (push runs exist only for `main`), and the `classifyBranch` call in `require-rc.mjs`
  (a malformed `rc/` name is red in `select` already).
- 6 set `continue-on-error: true` on a whole browser or hygiene job: suggestion 1.
- 1 removed a step from `docs-checks`: suggestion 2.

**One refused call.** The agent guard refused a command of mine that held a pointless `sed -i` on `/dev/null` beside a
search for the `backendOnly` helper in `rule-cases.mjs`. I parked it and did not read that helper. Change request 2 rests
on the case's own text and on the mutation, not on the helper.

### Answers to the driver

**1. What the planner and the finder may open: confirmed.**

- Planner (`scripts/ci-select/inputs.mjs`, `browserTestFile`): the name is normalised first, so `..` cannot climb out. It
  must then be `playwright.config.ts` or start with `e2e/`. The real path, symlinks resolved, must lie in the real `e2e/`
  folder. A settings file is refused by its name and by the name a link leads to. `workingTree` does not walk into linked
  folders. `exists` only looks a file up and opens nothing. `graph.mjs` follows only paths that start with `e2e/`.
- I recorded every read while planning a change to each file under `e2e/`, one at a time. The only file read outside
  `e2e/` was `playwright.config.ts`.
- Finder (`scripts/ci-select-selftest/drift.mjs`): it opens only tracked files that match the jest or Scala test pattern,
  never through a link and never a settings file. A path that a test names is only looked up in git's list.
- Its selftest goes red without the limit: removing the whole refusal, or any one of its four conditions, was red each
  time. For the planner, removing the real-path check, both path checks, the settings-file check or the graph's `e2e/`
  limit was red each time.
- I never ran the first version of the planner, nor `e2e-shard.mjs` with a part.

**2. The loosened guards.**

- `check-ci-backend-selftest-leg`: allows exactly one condition string on `backend-compile`. On a push `backend` is always
  true, and the verdict is red if it is not. Every path the sbt selftest covers selects the backend suite (a selftest
  says so). Sound.
- Verdict: stricter than before. It wants an exact result per job, from `select`'s answers and a fixed table per kind.
  "Skipped is fine", "success is fine", no check of `select`, no check of the values and no check of the kind were all
  red. Sound.
- R9 and R11: sound in the code. Browser jobs may have run or not, which is right, because `main` never claims a browser
  result. The old name of a renamed file is read, but no test holds it (change request 2).
- "No event or ref" rule: it no longer covers `hygiene`, `backend-compile` and `docs-checks`. Safe: `hygiene` and
  `backend-compile` really run on every push to `main`, reused or not, so a step that behaves differently on a pull
  request is still seen there. `docs-checks` holds copies of `hygiene` steps.
- Release gate: refuses on every doubt. Removing the job-list, base, fork or stack check was red. The lane's own mutation
  run (`evidence/final/mutate-nightly.txt`) shows 86 of 86 rules red, the version in the branch name included. The old
  "commit is older than this check" way through is gone.

**3. Does `rc/` cover what the nightly check on the exact commit covered? Yes, for the tests.** That check stood for the
three `sweep` legs. `rc` runs `e2e-sweep` with the same steps, services, environment and groups (a selftest compares them),
and the whole browser suite on top. The files are the same: the commit's tree equals the tested tree, and the tested head
held `main`'s previous tip. One difference to know: a night that turns red on the released commit _after_ the `rc/` merge
no longer stops the release. That follows from "one release gate" in the design. The nightly doc says it gates nothing.

**4. Old `frontend` steps: every one still runs on every pull request whose changes can break it.** I compared the old and
new `ci.yml` step by step: none is lost, and two are new (`check:e2e-areas`, `selftest:ci-select`). The steps of the other
jobs are unchanged, except for one environment value on the e2e shard step. I then ran 23 of the steps now in `frontend`
and recorded which repository files they open outside `frontend/`, `e2e/`, `helio-mcp/` and `scripts/`: only root
configuration, `playwright*.config.ts` and `shared-test-fixtures/`, all of which select the frontend suite. For the steps I
did not record (the frontend build, `check:helio-mcp-pack`, `check:landing-build`, `check:hosting-headers`,
`check:e2e-prod-build-projects[:selftest]`) I looked at the paths their scripts name instead. My own search for files that
jest and Scala tests read from another tree found nothing that `paths.mjs` misses. One corner case is suggestion 3.

**5. `e2e/areas.tsv`: 40 rows sampled across 14 of the 15 areas (none from `assistant`) against the spec files' names and
header comments: 0 wrong.** All 364 files have one row. Changing any one file that exists today under `e2e/` never makes
`select` red.

**6. Docs:** plain English, and true apart from change requests 3 and 4.

### Phase 3: UI Review — N/A

No product code changed; the driver ruled out servers and a UI phase.

### Overall: FAIL

### Change Requests

1. **[mechanical] `scripts/nightly-selftest/mutations.mjs` grew from 395 to 471 lines.** `CONTRIBUTING.md` line 71: a
   change that pushes a source file past about 400 lines splits it in the same pull request. `mutations-2.mjs` has 97
   lines. Move entries there (the release and `e2e-slow.yml` ones, for example) so both files stay under 400, and run
   `selftest:nightly -- --mutate` again: still 86 of 86.
2. **The R9 rename case does not test a rename.** `scripts/ci-main-reuse-selftest/rule-cases.mjs`, "a file moved out of
   the backend needed the suite the run left out": the run left out the frontend, and the _new_ name
   (`frontend/src/A.ts`) alone already asks for the frontend. With `f.previous_filename` removed from `selection` in
   `scripts/ci-main-reuse/facts.mjs` all cases stay green. This is the rule that stops `main` from accepting a run that
   left out the backend after a backend file was moved away. Add a case with a `task/frontend/...` branch whose run left
   out the backend, and one merged file
   `{ filename: "frontend/src/A.ts", previous_filename: "backend/src/main/scala/A.scala" }`. Expect a full run because a
   backend job is `skipped, not success`. Show it red without `previous_filename`. Give the present case a title that says
   what it tests.
3. **`docs/dependency-management.md` is no longer true about auto-merge.** Around line 133 it says that a
   `react-grid-layout` fix "would merge on green CI, although CI catches the drag fault only partly". A Dependabot pull
   request now runs no browser test unless it touches `e2e/`, so its CI no longer drags anything in a browser. Correct the
   sentence, and say in "Auto-merge policy" that patch and minor updates merge without a browser test, and that the night
   run or the `rc/` pull request finds such a fault later. The design lists this risk, but no doc for readers does.
4. **Nothing says that the `browser:<area>` labels must exist on GitHub.** A label can only be set on a pull request after
   it has been created in the repository. Add to `docs/ci-suites.md` ("Running part of the browser suite") that there is
   one label per area and how to create it (`gh label create "browser:<area>"`), also for a new area. List "create the 15
   labels" among the steps at the merge. Creating them is not the executor's job.

### Non-blocking Suggestions

1. **`continue-on-error: true` on a whole job makes its failure count as `success` in `needs`**, so `ci-complete` would be
   green with a red job. The structure selftest forbids this only for `select`; on `e2e`, `e2e-part`, `e2e-sweep`,
   `e2e-prod-build` and `hygiene` it went unnoticed, and in `e2e-slow.yml` too. The gap is older than this change and needs
   someone to write that line, but this is the only merge check. One loop over all jobs in `structure.mjs`, and the same in
   the nightly structure cases, closes it. I recommend doing it in this round. (That the selftests miss it is measured. How
   GitHub reports such a job is its known behaviour, which I did not test.)
2. Removing a check from `docs-checks` goes unnoticed (tried with `check:no-credential-leak`). A fixed list of its commands
   in the structure selftest would hold it.
3. `scripts/type-check-coverage.test.js` fails for any tracked `.ts` file outside the three type checks, except under
   `openspec/`. A `.ts` file added under `docs/` or `backend/` on a branch without the frontend suite would show up only at
   the next frontend run. That test is green, so there is no such file today.
4. `docs/nightly-browser-checks.md`, "Cost": "The 20 long jobs run at once are the account's limit" is hard to read.
   Better: "The account runs at most 20 jobs at once, so some legs wait."
5. A few changed lines in `CONTRIBUTING.md`, `docs/backend-image.md`, `docs/ci-main-reuse.md` and `e2e/README.md` are much
   longer than the lines around them. Wrap them.
