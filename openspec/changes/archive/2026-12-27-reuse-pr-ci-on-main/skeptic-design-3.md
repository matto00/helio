## Skeptic Report — design gate (round 3, skeptic-design-3.md)

I could not find a merge that these rules report green when the tested tree or the tested jobs differ, or when main's own
run of the skipped jobs would have given another answer. All earlier requests are resolved. HEAD reviewed: 8c5e5b1c2
(the artifacts are uncommitted).

### What I verified (with evidence)
- **Same tree.** Live ruleset "main - no delete" is active on the default branch, with `non_fast_forward` and empty
  `bypass_actors`. So if P is an ancestor of H, every base the PR run can have used is too, and its merge has H's tree.
  This holds for squash, merge and rebase merges; the repository allows all three.
- **The records answer as designed.** Replayed R3, R4, R5, R6 and R8 with read-only `gh api` on the last 6 merges (#1595,
  #1605, #1592, #1602, #1594, #1593): one PR each with a matching `merge_commit_sha`, one PR per branch, no base-change
  event, `behind_by 0`, and a green ci.yml run whose `head_commit.tree_id` equals main's tree. R7, R9 and R10 were not in
  this replay.
- **R10 closes the round 2 hole.** Read `scripts/check-openspec-hygiene.mjs`: every ref- or age-dependent error is about a
  directory under `openspec/changes/` other than `archive`; the archive check reads files only. With R10 the check has
  nothing left that depends on a ref or the clock. R10 costs nothing in practice: none of the last 60 first-parent commits
  of main had such an entry.
- **No other skipped step depends on the event, a ref or history.** Read all of ci.yml and the e2e-setup action. Event or
  ref conditions exist only in `backend-compile` (kept) and the two e2e saves (moved to `main-caches`). A search of the
  scripts, frontend, e2e and backend trees for `GITHUB_*`, `process.env.CI` and git calls found no other case.
  `check:migration-versions` reads the working tree, so a duplicate would already fail the PR.
- **Wiring.** `!cancelled()` runs the gated jobs when `reuse` is skipped or failed, and an empty output is not `true`.
  `backend` keeps its dependency on `backend-compile` explicitly. A failed kept job makes `ci-complete` red under reuse.
- **HEL-2263.** Its branch changes the ci.yml matrix lists and the shard scripts only; R9 reads the matrix from ci.yml.
- **Consumers of main's runs.** The two `workflow_run` consumers are the cache janitor and dependabot auto-merge
  (pull_request runs only). The timing commands take run ids by hand, and the docs task covers that.
- **Spec deltas.** `openspec validate reuse-pr-ci-on-main --strict` passes. No other existing spec requires the skipped
  jobs on each main push, apart from the note below on `e2e-ci-sharding`, which task 4.1 covers.

### Stated selection criterion
"The tested tree therefore has to be derived." and "No timestamp, log or merge ref is needed." The rejected options are
judged on "needs a right, and PR code writes logs", "forgeable" and "recomputing the merge with a guessed B".

### Prior change requests
- skeptic-design-1.md #1: "**R4 does not name the records, and the obvious one misses the common case.**" [...]
  "Required: state in D2 that either event (`base_ref_changed` or `automatic_base_change_succeeded`) means a full run and
  that a full or multi-page event list is doubt. Make task 5.2 require one failing case for each event."
  - either event is a full run: RESOLVED (D2, R4)
  - a full event list is doubt: RESOLVED (R4, "a full page of events (100) is doubt")
  - one case per event: RESOLVED (task 5.2)
- skeptic-design-1.md #2: "**The timing-data criterion is changed without saying so.**" [...] "Required: say in proposal.md
  that this criterion is met by the linked PR run's artifacts and not by a job on main, with the reason, and have it named
  in the PR description so the owner sees it. Add a task that proves the replacement: take one merged PR run, list its
  timing artifacts, and run one regeneration command (for example `e2e-shard.mjs weights`) on them."
  - disclosed with the reason: RESOLVED (proposal.md, "Timing data, a changed reading of the ticket")
  - named in the PR description: RESOLVED (task 6.2)
  - proof task: RESOLVED (task 5.9)
- skeptic-design-1.md #3: "**Nobody is assigned to read the D7 probe.**" [...] "Required: add a delivery step to tasks.md
  that reads the probe's output on this PR's own CI run before the merge and records whether the token or the anonymous
  retry answered. The probe must print that. State what happens on failure (do not merge as finished, or ask the owner for
  `actions: read`), and name who checks the first eligible main run."
  - delivery step: RESOLVED (task 6.1)
  - the probe prints which access answered: RESOLVED (D7)
  - action on failure: RESOLVED (D7)
  - who checks the first main run: RESOLVED (D7, task 6.2)
- skeptic-design-2.md #1: "**`check:openspec` gives a different answer on main than on the PR for the same tree, and the
  design skips it.**" [...]
  - "Keep the check on main under reuse. Either run `check:openspec` [...] in a kept job whose checkout creates
    `origin/main`, or add a rule that M's tree has no directory under `openspec/changes/` other than `archive`, else a full
    run. The rule must read M's tree and not the P...M file list": RESOLVED (R10, "read from M's tree, not from P...M")
  - "Correct the sentence in proposal.md, and state in design.md D3 or D4 the premise that every skipped step depends only
    on the tree, with `check:openspec` as the known exception and how it is handled.": RESOLVED (proposal.md "Why"; D3,
    "Premise of skipping")
  - "Add a task with a test that goes red without the fix [...]: same tree, completed unarchived change, main is not
    reported green by reuse.": RESOLVED (task 5.4 "R10 case", with 5.3's mutation of each rule)
  - "Add the behaviour to the `ci-main-result-reuse` spec delta, as a scenario.": RESOLVED (scenario "unarchived OpenSpec
    change on main")

### Criterion drift
Unchanged. The quoted statements and the rejected options are the same as in rounds 1 and 2.

### Verdict: CONFIRM

### Non-blocking notes
- D2: a blank line before the R10 row takes it out of the table. Join it so that nobody reads nine rules.
- D3's structure test looks at a step's `if`, `run` and `env`. Let it also look at `with:` (a checkout `ref` or
  `fetch-depth`) and at the environment names `GITHUB_REF`, `GITHUB_BASE_REF` and `GITHUB_EVENT_NAME`. A script in a gated job that reads
  `origin/main` by itself stays invisible to this test; the docs rule in task 4.1 is the guard, so write it clearly.
- Task 5.6 is the only check that GitHub's merge ref was current for H when the run started. If one mismatch appears,
  stop and report it; do not only record it.
- R8: the run can still be `in_progress` for some seconds after `ci-complete` turns green. A very quick merge then runs in
  full. That is safe; let the reason line say so, because it will look odd.
- Tasks 5.2 and 5.4 have their extra cases on lines that start without a word of connection. Make them their own checkboxes
  so none is missed.
