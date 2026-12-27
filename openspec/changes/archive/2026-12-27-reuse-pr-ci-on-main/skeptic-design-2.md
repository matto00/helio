## Skeptic Report — design gate (round 2, skeptic-design-2.md)

The three round 1 requests are resolved, and I still cannot break the tree proof (D1, R1-R9). I refute on one new,
reproduced defect. "Same tree" does not mean "same result" for one step that the design skips: `check:openspec` in
`frontend` also reads git refs. It passes on the PR and fails on main for the same tree, so under reuse main would be
green where it is red today. HEAD reviewed: 8c5e5b1c2 (the artifacts are uncommitted).

### What I verified (with evidence)
- **The defect (Change Request 1).**
  - `scripts/check-openspec-hygiene.mjs` reports a completed, unarchived change as overdue when it is reachable from
    `origin/main` or `main`. If neither ref exists, it uses the 14-day age only.
  - Real PR run 52128448128, job `frontend`: checkout fetches only `refs/remotes/pull/1595/merge`. The step prints
    "could not resolve origin/main or main as a base ref; evaluating archival staleness only."
  - Real main run 52137452251 for the same change: checkout fetches `refs/remotes/origin/main`. The notice is absent, so
    the base-branch rule was evaluated.
  - Reproduced in a scratch repo with one commit holding a completed change `demo`. With only the PR ref: "openspec/ is
    clean", exit 0. With `refs/remotes/origin/main` on the same commit: "complete (1/1) but not archived - overdue:
    reachable from origin/main", exit 1.
- **Other steps that could differ between a PR and main on one tree.** Searched ci.yml for `github.event_name`, `github.ref`,
  `vars.` and `secrets.`, and the scripts, tests and build files for `GITHUB_*` and git ref or history reads. Conditional
  steps are only in `backend-compile` (kept) and the e2e-setup saves (moved to `main-caches`). `check:migration-versions`
  reads the working tree and `check:repo-integrity` reads one git config key. I found no other ref-dependent check.
- **D1.** Ruleset "main - no delete" is active on the default branch, with `non_fast_forward` and empty `bypass_actors`.
  With P an ancestor of H, every base the PR run can have used is an ancestor of H.
- **D4, npm cache.** `security`, `frontend` and `frontend-jest` use the same three lockfiles, so `security` saves that key.
- **HEL-2263 at 90aed1cff.** It changes the matrix lists to 6 and 17 legs and adds no job. R9 parses the matrix, so it holds.
- **Spec deltas.** `openspec validate --strict` passes. The three MODIFIED blocks keep every scenario of the originals.

### Stated selection criterion
"The tested tree therefore has to be derived." and "No timestamp, log or merge ref is needed." The rejected options are
judged on "needs a right, and PR code writes logs", "forgeable" and "recomputing the merge with a guessed B".

### Prior change requests
- skeptic-design-1.md #1: "**R4 does not name the records, and the obvious one misses the common case.**" [...]
  "Required: state in D2 that either event (`base_ref_changed` or `automatic_base_change_succeeded`) means a full run and
  that a full or multi-page event list is doubt. Make task 5.2 require one failing case for each event."
  - either event is a full run: RESOLVED (D2 R4 names both)
  - a full event list is doubt: RESOLVED (R4 "a full page of events (100) is doubt")
  - one case per event: RESOLVED (task 5.2, second line)
- skeptic-design-1.md #2: "**The timing-data criterion is changed without saying so.**" [...] "Required: say in proposal.md
  that this criterion is met by the linked PR run's artifacts and not by a job on main, with the reason, and have it named
  in the PR description so the owner sees it. Add a task that proves the replacement: take one merged PR run, list its
  timing artifacts, and run one regeneration command (for example `e2e-shard.mjs weights`) on them."
  - disclosed with the reason: RESOLVED (proposal.md, "Timing data, a changed reading of the ticket")
  - named in the PR description: RESOLVED (proposal.md, task 6.2)
  - proof task: RESOLVED (task 5.9)
- skeptic-design-1.md #3: "**Nobody is assigned to read the D7 probe.**" [...] "Required: add a delivery step to tasks.md
  that reads the probe's output on this PR's own CI run before the merge and records whether the token or the anonymous
  retry answered. The probe must print that. State what happens on failure (do not merge as finished, or ask the owner for
  `actions: read`), and name who checks the first eligible main run."
  - delivery step: RESOLVED (task 6.1)
  - the probe prints which access answered: RESOLVED (D7, `access: token` or `access: anonymous`)
  - action on failure: RESOLVED (D7, not merged as finished; the owner is asked for the rights)
  - who checks the first main run: RESOLVED (D7 and task 6.2, the driver)

### Criterion drift
Unchanged. The three quoted statements and the rejected options are the same as in round 1.

### Verdict: REFUTE

### Change Requests
1. **`check:openspec` gives a different answer on main than on the PR for the same tree, and the design skips it.**
   Main's push run is the only CI run that evaluates the "reached main unarchived" rule, which is a requirement in
   `openspec/specs/openspec-archival-hygiene/spec.md` ("Change escaped to the base branch unarchived"). A merge whose only
   problem is a completed, unarchived change directory satisfies R1-R9 (`openspec/` is not in R7), so main reports green
   and links a PR run that never evaluated the rule. This contradicts proposal.md ("The second run on main proves nothing
   when main's tree is the tree the PR already tested") and the criterion that main jobs doing more than test still run.

   Required:
   - Keep the check on main under reuse. Either run `check:openspec` (with the pinned openspec CLI install) in a kept job
     whose checkout creates `origin/main`, or add a rule that M's tree has no directory under `openspec/changes/` other
     than `archive`, else a full run. The rule must read M's tree and not the P...M file list: with the file list, the
     next unrelated merge would turn main green while the escaped change is still there.
   - Correct the sentence in proposal.md, and state in design.md D3 or D4 the premise that every skipped step depends only
     on the tree, with `check:openspec` as the known exception and how it is handled.
   - Add a task with a test that goes red without the fix (R1 of the verification law): same tree, completed unarchived
     change, main is not reported green by reuse.
   - Add the behaviour to the `ci-main-result-reuse` spec delta, as a scenario.

### Non-blocking notes
- The premise can break again: a later step in a gated job that reads `github.event_name`, `github.ref` or git refs would be
  skipped silently. The D8 structure test could fail when a gated job in ci.yml contains a step conditional on event or ref,
  other than the e2e-setup saves. At least write the rule in `docs/ci-main-reuse.md`.
- `openspec/specs/e2e-ci-sharding/spec.md` has a scenario "5 consecutive all-green main runs complete after a change to the
  leg count". HEL-2263 is such a change, and reused main runs have no e2e legs. Say in the docs that only full main runs
  count, or that the linked PR runs do.
- D6: the verdict should also be red when `reuse` is `true` but the PR number or run id is empty, so a green reuse always has
  its link.
- D6's rule that a reuse answer off a main push is red is in the design but not in the spec delta or named in task 5.4.
