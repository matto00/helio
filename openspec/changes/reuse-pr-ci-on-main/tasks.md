## 1. Backend

- [ ] 1.1 Not applicable: no backend code changes

## 2. CI decision scripts

- [x] 2.1 `scripts/ci-main-reuse/workflow.mjs`: expected job names (matrix legs) from ci.yml; unknown shapes throw
- [x] 2.2 `scripts/ci-main-reuse/github.mjs`: GET client with timeout, bounded retries, one anonymous retry on 403
- [x] 2.3 `scripts/ci-main-reuse/decide.mjs`: rules R1-R10 as a function over an injected client; every doubt is a full run
- [x] 2.4 `scripts/ci-main-reuse/verdict.mjs`: the `ci-complete` verdict (D6)
- [x] 2.5 `scripts/ci-main-reuse.mjs`: `decide`, `probe`, `verdict`; `decide` and `probe` always exit 0

## 3. Workflow

- [x] 3.1 `e2e-setup` action: input `caches-only` (D4)
- [x] 3.2 ci.yml: `reuse` and `main-caches` jobs, conditions on the six gated jobs, off switch (D5, D9)
- [x] 3.3 ci.yml: `ci-complete` needs and verdict step (D6); probe and selftest steps in `frontend` (D7, D8)
- [x] 3.4 Update the ci.yml comment that says a skipped job counts as success

## 4. Docs

- [x] 4.1 `docs/ci-main-reuse.md`: the rules in plain words, what still runs, off switch, forcing a full run, the
      ruleset D1 needs, no ref-dependent step in gated jobs, and that leg-count acceptance runs must be full or PR runs
- [x] 4.2 `e2e/README.md` and `MISTAKES.md`: under reuse, timing reports are in the linked PR run; what green main means

## 5. Tests

- [x] 5.1 Red first: commit the selftest's failing run as `.txt` evidence before the implementation
- [x] 5.2 One case per rule R1-R10 that starts from a passing merge and changes one fact; plus error, timeout, truncation
      R4 has one case for `base_ref_changed` and one for `automatic_base_change_succeeded`
- [x] 5.3 Mutation run: removing any one rule makes a named case fail (evidence file)
- [x] 5.4 Verdict cases and real-ci.yml structure cases, with mutations; include `caches-only` (Java, sbt, backend, browser,
      health and Vite steps off, both saves possible, `main-caches` passes both save inputs), a ref-dependent step
      in a gated job, reuse off a main push, reuse without its ids
      R10 case: same tree, a completed unarchived change that came in with an EARLIER merge, still a full run
- [x] 5.5 Replay at least 30 recent merges read-only with `probe`; record answers and reasons
- [x] 5.6 Ground truth: for at least 20 of them read the tested merge commit from the run's log and compare its tree with
      main's; record any mismatch
- [x] 5.7 Release proof without a release: list what the release scripts and deploy workflows read
- [x] 5.8 Existing workflow guards and their selftests pass
- [x] 5.9 Timing replacement: list one merged PR run's timing artifacts and run `e2e-shard.mjs weights` on them (evidence)
- [x] 5.10 A PR that is part of a stack gives a full run (D10), red case first; a push of several commits still reuses

## 6. Delivery (orchestrator, needs GitHub)

- [ ] 6.1 Before the merge, read the probe step on this PR's own CI run: `access: token` is required (D7)
- [ ] 6.2 PR description names the timing-data reading; hand the first eligible main run's check to the driver
