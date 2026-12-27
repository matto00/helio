## Skeptic Report — design gate (round 1, skeptic-design-1.md)

The core proof is sound and I could not break it. I refute on three specific gaps: one lets a run against another base
pass rule R4, one is a changed acceptance criterion that is not disclosed, and one is a check that nobody reads.
All three are text edits to the artifacts; the approach stays. HEAD reviewed: 8c5e5b1c2 (the artifacts are uncommitted).

### What I verified (with evidence)
- **D1, the tested tree.** If P is an ancestor of H, every base B the PR run can have used is an ancestor of H, so the
  merge gives H's tree. This needs main to be append-only: the live ruleset "main - no delete" has `non_fast_forward`
  and an empty `bypass_actors`. Confirmed.
- **Value.** Replayed the last 40 first-parent commits of main with local git: 39 have P as an ancestor of H and equal
  trees; #1385 has neither and would correctly run in full. 10 of the 40 touch the R7 paths.
- **R7's API.** Compare for #1595 returned `behind_by 0` and 140 files, although I asked for `per_page=1`, so the file
  list does not follow the commit paging.
- **R8.** `path` on real pull_request runs is exactly `.github/workflows/ci.yml`; `head_commit.tree_id` is present;
  `pull_requests` is mostly empty after the merge, as the design says.
- **R9, partial rerun.** Run 52128448128 (attempt 3): `filter=latest` lists all 28 jobs, the untouched ones with their
  original times; legs are named `e2e (8)`. This is what the design assumes. After HEL-2263 a run has more than 30 jobs
  (the default page), so the client needs `per_page=100`; the truncation rule fails safe if it is forgotten.
- **R3.** `commits/<M>/pulls` returns the PR with the matching `merge_commit_sha`.
- **Actions semantics.** `!cancelled()` makes a gated job run when `reuse` is skipped (PRs) or has failed; an empty output
  is not `true`. "Re-run failed jobs" keeps the `reuse` output and the verdict stays right. "Re-run all jobs" is attempt 2,
  so a full run. A lost `reuse` runner makes `ci-complete` red, not green.
- **D4, caches.** In `e2e-setup/action.yml` the two e2e caches are saved only through leg 1's inputs, and nothing in the
  restore, install and save steps needs Java or the backend. The janitor needs no change.
- **HEL-2263** only changes the matrix lists and the shard scripts; R9 reads the matrix, so no conflict in meaning.
- **Releases.** `git grep` over `scripts/release` and the workflows finds no reader of check runs or CI runs. The only
  `workflow_run` consumers are the janitor (main) and dependabot-auto-merge (pull_request runs); neither is affected.
- **Existing guards.** `check-ci-complete-needs` accepts jobs with an `if:`; the new jobs only have to be in `needs`.

### Stated selection criterion
"The tested tree therefore has to be derived." and "No timestamp, log or merge ref is needed." The rejected options are
judged on "needs a right, and PR code writes logs", "forgeable" and "a guessed B".

### Verdict: REFUTE

### Change Requests
1. **R4 does not name the records, and the obvious one misses the common case.** "its base was never changed" will be read
   as the `base_ref_changed` issue event. GitHub writes a different event, `automatic_base_change_succeeded`, when it moves
   a stacked PR because its base branch was deleted, and this repository has `delete_branch_on_merge: true`. Checked on
   the REST issue-events endpoint: facebook/react#38401, vercel/next.js#103643 and pulumi/pulumi#26118 have only the
   automatic event, with no `base_ref_changed`.
   Why it matters: a green run of H made against base X, where X has a weakened ci.yml, has the same head, branch, path and
   possibly the same job names. After the automatic move R3, R5, R6, R7, R8 and R9 all hold; only R4 stops it. This is
   the exact case that R4's "Stops" cell names.
   Required: state in D2 that either event (`base_ref_changed` or `automatic_base_change_succeeded`) means a full run and
   that a full or multi-page event list is doubt. Make task 5.2 require one failing case for each event.
2. **The timing-data criterion is changed without saying so.** The ticket says jobs on main "uploading timing data, still
   run". The design does not run them (the JUnit, jest and Playwright uploads are inside the skipped jobs) and points
   to the PR run's artifacts instead. That is a sensible answer, because the upload has no data without the tests, but
   proposal.md does not mention it, and it calls the skipped jobs "pure test jobs", which hides it.
   Required: say in proposal.md that this criterion is met by the linked PR run's artifacts and not by a job on main, with
   the reason, and have it named in the PR description so the owner sees it. Add a task that proves the replacement:
   take one merged PR run, list its timing artifacts, and run one regeneration command (for example `e2e-shard.mjs
   weights`) on them.
3. **Nobody is assigned to read the D7 probe.** The design calls it "the only way to prove the token can read the records
   before a merge depends on it", but the step is `continue-on-error` and no task reads it. If the token gets 403 and the
   anonymous retry hits the shared runner IP's 60 requests per hour, every main run is full for ever and all is green: the
   change would do nothing and nobody would notice.
   Required: add a delivery step to tasks.md that reads the probe's output on this PR's own CI run before the merge and
   records whether the token or the anonymous retry answered. The probe must print that. State what happens on failure
   (do not merge as finished, or ask the owner for `actions: read`), and name who checks the first eligible main run.

### Non-blocking notes
- The action's `caches-only` input is part of the D4 rule but no task tests it. Add a structure case to 5.4: with the input
  true, the Java, sbt, backend, browser, health and Vite steps are off and both save steps can still run; `main-caches`
  passes both save inputs.
- D6 should reject `reuse == 'true'` on any event other than `push`, so the verdict does not depend on the job `if:` alone.
- D3 says only "run/job records" are read; D2 and the spec also use PR, issue-event, commit and compare records. Align it.
- D1 depends on the ruleset. Write in `docs/ci-main-reuse.md` that main must keep its non-fast-forward rule while reuse is on.
- R3 retries for 60 s because of lag. Treat an empty PR list as lag and a list with a different PR as an answer.
