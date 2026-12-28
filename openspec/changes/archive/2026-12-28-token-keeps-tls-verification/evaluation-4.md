## Evaluation Report — EVAL_CYCLES=1 (evaluation-4.md)

Reviewed commit: 69157a6de58d2806fb6e4f2d103548206b50fbb2, base c0708b141c015ce23e7e2d58ea8a79f15209826e (resolved live).
A narrow run: the difference from eee573c8b, which evaluation 3 passed. Raw output:
`/home/matt/Development/helio/.concertino/runs/HEL-2281/evidence/.concertino/scratch/HEL-2281/eval4/leg.txt`.

**HEL-2281: PASS**
**HEL-2305: PASS**

### Phase 1: Spec Review — PASS

- **What changed since eee573c8b.** Outside `openspec/`, one file: `scripts/check-ci-backend-selftest-leg.selftest.mjs`.
  Inside it: both changes moved to the archive (66 files unchanged, plus one line in `changed-files.md`), two reports
  added, two specs updated and one new. No product code, workflow or hook changed.
- **Synced specs.** Every line of the three archived deltas is in its main spec. `sql-connection-tls` no longer says that
  an MCP update can turn verification off, `source-config-edit` has the name-only rename, and `test-rules-check` has a
  purpose and all its requirements. The two updated specs lose only the lines that the deltas replace.

### Phase 2: Code Review — PASS

- **The cause was as described.** The old selftest on the present `ci.yml` fails only "shallow checkout: fails": it changed
  the first `fetch-depth: 2`, which HEL-2305 had put in `frontend`. Evaluations 1 to 3 missed it, because this selftest
  runs in CI only and I did not run it.
- **Every mutation hits the right job.** I recorded which job differs in each text given to the checker. The matrix and
  `max-parallel` cases change `backend`; the step, condition, decision and checkout cases change `backend-compile`; the
  moved step changes both.
- **Nothing was weakened.** The cases and expected messages are the same as before. A mutation whose text is missing from
  its job now throws, where before a match in any job was enough.
- **The selftest can fail.** With each of the checker's eight rules switched off in turn, it went red on the cases of that
  rule. My first attempts at the decision step rule crashed the checker, so I repeated it; the repeat is at the end of
  the file.
- **Gates on HEAD, exit 0:** `check:ci-sbt-guard` and its selftest, `check:test-rules` and its selftest, parity and its
  selftest, lint, format, OpenSpec, spec structure, credential leak and `check:ci-complete-needs`.
- **The executor's list of CI steps.** 82 rows, all exit 0, and every row is a step in `ci.yml`. Three npm steps of
  `ci.yml` are not in it: `check:ci-complete-needs` (I ran it), `selftest:ci-sbt` and `npm test`. The last two belong to
  other jobs, and this fix does not touch what they read. I re-ran 11 of the 82, with the same result.
- **CI.** The only run on this PR is for 7e367ee5c, before the fix. `frontend` failed at `check:ci-sbt-guard:selftest`.
  The other red jobs were cancelled, not failed, so CI has not yet tested the backend, jest or e2e parts of this branch.
  `check:test-rules` was skipped, so its time in CI is still unknown.

Issues: none.

### Phase 3: UI Review — N/A

No UI change. No server was started.

### Overall: PASS

### Non-blocking Suggestions

- Read the time of the two `check:test-rules` steps in the next CI run (limit 10 s together).
