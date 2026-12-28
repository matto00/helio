## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed: `54d64c5afb3cb4499d7d533be57b1f579473db47` against base `ab6773942` (resolved live).

Short answer to the deciding question: yes, the same faults are still caught in every shortened, moved or removed test
I checked. The change fails on one new rule that does not do what its spec says, and on false statements in prose.

### Phase 1: Spec Review — FAIL

Issues:

1. `specs/precommit-ci-parity-guard/spec.md` says the parity guard SHALL fail "when the skip is not decided by the scope
   script alone". It does not. See change request 1.

Passed:

- AC1 to AC5, AC7 behaviour and AC8. AC6: all 16 removed classes are named in `removal-approvals.md`. The owner answered
  12 by name; the other 4 rest on the general approval, which is stated openly there.
- `OutputHistoryBatchedThinSpec` went back to its old form. Design D3 allows that and `timings.md` says it.
- Task 6.3 is open on purpose: the one full backend suite runs after `main` is merged. It must run before merge.

### Phase 2: Code Review — FAIL

Issues: change requests 1 to 3.

Gates. Reused after reading the records (same code key): lint, format:check, scala-quality, check:openspec. The script
self-test records are from `bb1a3642a`; no script, hook or workflow file changed after it. Run by me:
`selftest:precommit-scope` (30 of 30), `check:ci-backend-selftest-leg` and its selftest, `selftest:ci-sbt` under strace.
The full backend suite was not run, by the owner's rule. Full jest suites so far: three, all in commit hooks.

What I attacked, and the result:

- **TogetherCases** (code read, recorded runs). Each case is bound to its own test, all throwables are kept and rethrown, a
  case is timed from its own start, and bounds are measured inside the case. The f4 run shows one failing case in a group
  of five turning only its own test red. No fault found.
- **RequestCpu fast path** (recorded figures). In the 60 single baselines of the after-runs the worst reads 1050 ms against
  a normal 550 ms, a factor 1.9. A fault at the old limit (0.8 of 550 ms = 440 ms) gives 0.42 there, still over the fast
  limit of 0.40. In the fault run the lowest fast ratio on a faulty path was 0.71. A throwing request ends the test at once.
- **HELIO_MEASURE.** Without the flag, the checks that ran before still run: `DefaultReadHeap` now picks the page by the
  estimate it checks, and is red at 394 MB over 384. `BigQueryReadHeap` gained two assertions.
- **WebhookIngestCapacity.** The 408 check covers the same code: `BodyReadDeadline` is a constant, not part of the
  injected settings.
- **Removed classes.** I read the bodies at the base. Live parts are covered at the current schema: four CHECK constraints
  by name, `pipeline_roots` policies with the new UPDATE, the `lower(email)` index, both audit tables, `panels.kind`. Each is
  red in `red-d6.txt`. `RlsPolicyGuardSpec:187-190` holds the audit tables' policy names.
- **precommit-scope** (own probes, real commits). Intent-to-add code beside a report, a mode-only code change, a subfolder
  commit with `diff.relative`, `cherry-pick -n`, a squash merge and an odd file name: no code got past the skip.
- **sbt self-test decision** (own probe). strace shows the self-test opens or starts only files that `COVERED` lists. A
  `main` push always answers `true`, also when it reuses a PR result.
- **Credential self-test.** The guard is byte-identical to the base. All eight removed scans directly follow a green scan
  of the same tree. The forced-skip switch exits 1 with `CI` set.
- **Numbers.** The sums in `timings.md` (554 s, 226 s, 25.2 s, RequestCpu) match `backend-times.txt`.

### Phase 3: UI Review — N/A

No UI behaviour changed. The one frontend file is a comment in a test.

### Overall: FAIL

### Change Requests

1. **The parity guard misses a skip that the scope script does not decide.** `scripts/check-precommit-ci-parity.mjs:77-109`
   (`SKIP_RELATED`, `checkHookSkip`) looks for the words exit, exec and return. I changed the real hook text in memory and the
   guard reported no error for each of these:
   - `if [ -z "$HELIO_FAST" ]; then` around everything from lint to jest;
   - `[ -n "$HELIO_FAST" ] || npm test`;
   - `if git diff --cached --name-only | grep -q frontend; then npm test; fi`;
   - `check:no-credential-leak` inside `if [ -n "$X" ]; then ... fi` before the exit, so the always-run part is conditional;
   - `npm run lint || true`, and `set -e` removed.

   Fix: turn the rule round. Apart from blank lines and comments, a hook line must be `set -e` (required, before the first
   check), exactly `npm run <name>` or `npm test`, or part of the one allowed block. Today's hook already has only such
   lines. Add selftest cases for a wrapped code check, a wrapped always-run check, `|| true` and a missing `set -e`.
   `check-precommit-ci-parity.selftest.mjs` is at 410 lines, so put the skip cases in a file of their own, or fold them.
   Probe: `.concertino/scratch/HEL-2298/eval/parity2.mjs` in the main checkout.

2. **The prose says all four always-run checks read the report files. Two do not.** The change's own measurement
   (`hook-openspec-trace.txt`; `self-test-faults.md`, 5.1) shows that `check:repo-integrity` and `check:spec-structure` open
   nothing under `openspec/changes/`; `check-spec-structure.mjs:44` reads `openspec/specs`. Correct these to say that two
   read the reports and the other two are cheap checks that always run:
   - `.husky/pre-commit:9-10`
   - `CONTRIBUTING.md:242-243`
   - `MISTAKES.md:483-484`
   - `scripts/check-precommit-ci-parity.mjs`: the comment on `ALWAYS_RUN` (line 69) and the error text at line 105
   - `scripts/precommit-scope.selftest.mjs:254` (case name)
   - the first sentence of the requirement in `specs/precommit-ci-parity-guard/spec.md`

3. **A comment about the forced-skip switch is no longer true.** `check-no-credential-in-agent-surface-selftest/harness.mjs`,
   the block above `forcedSkip`, still says the hook "can only ADD a synthetic skipped case, never clear or suppress a real
   one". A forced run now runs no case, so outside CI it exits 0 and hides every real failure and skip (I ran it: exit 0,
   "OK WITH SKIPS"). The behaviour is accepted in design D1. Say in the comment that only the CI branch (exit 1) stops the
   switch from giving a green run, and that outside CI the summary line is the only sign.

### Non-blocking Suggestions

- `check-ci-backend-selftest-leg.mjs` accepts an `env:` on the decision step that fakes `GITHUB_EVENT_NAME`, a `ref:` on the
  checkout, and a `needs:` on the job. All are far-fetched; comparing the decision step's keys would close the first.
- Design D3 still lists `OutputHistoryBatchedThin` (44 -> ~25) and `ApiRoutesCoreWiring:195` as the limiter fault. A
  half-line each would match the final state.
- `timings.md` says "except the three noted", but the table does not mark which three.
- `.github/workflows/ci.yml:370`: the added sentence makes one 201-character comment line; wrap it.
