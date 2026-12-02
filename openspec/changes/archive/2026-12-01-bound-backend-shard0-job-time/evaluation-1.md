## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD 33ba21433adacf82836e78cd5ac1a18a950a1fe9 against base c735dff76 (resolve-review-base.sh, live).

### Phase 1: Spec Review — FAIL

- AC "backend (0) no longer hits the job timeout after a green test step": addressed by three levers (faster prune,
  selftest moved to the last leg, 15 -> 16 min with a stated reason, plus regenerated weights). PASS, pending task 3.3.
- AC "PR records shard durations before and after": before is committed (evidence/before-timings.txt). After is task
  3.3, deliberately deferred until the PR's CI run; not a FAIL reason by itself.
- Commit order (red first, C12): 54a4e2c88 commits before-timings.txt and the extraction script before any script or
  workflow edit; 0c5be23a3 commits the phase breakdown before the rewrite (5948992fb). Spot check: run 46708494300 a1
  `backend (0)` 18:36:20 -> 18:51:42 = 922 s, cancelled, matching the evidence. PASS.
- No CI guarantee weakened: every test still runs (exact partition, below); main-only prune and both saves unchanged
  (ci.yml:347-368, still `matrix.shard == 0`, no continue-on-error); PR canary prune still on every leg
  (ci.yml:303, no shard condition); hang-diagnostics selftest still runs once per run (ci.yml:320, `matrix.shard == 3`).
  PASS.
- Scope: CI files, the prune script and selftests, the weights tsv, change artifacts. No product code. PASS.
- **Spec divergence**: the change's own ADDED requirement says "The compile-cache prune SHALL keep and drop exactly
  the same content as before any speed change", and ci.yml:345-346 documents the prune as deliberately fail-loud. The
  rewrite does not keep that on an input where `find` cannot traverse OUT_DIR (see Phase 2, CR 1). FAIL.
- CONSTRAINTS in workflow-state.md: empty. N/A.

### Phase 2: Code Review — FAIL

Gates run by me, fresh, in WORKTREE_PATH (TMPDIR per C13):
- `npm run selftest:ci-prune-sbt-cas`: all checks passed.
- `npm run selftest:ci-sbt`: all checks passed (42 s).
- `npm run check:precommit-ci-parity` OK; its selftest 14/14.
- `prettier --check` on every parseable changed file: clean. `eslint --max-warnings=0` on both changed .mjs: clean.
  `bash -n scripts/ci-prune-sbt-cas.sh`: ok.
- backend/**: the only backend change is `backend/project/test-suite-weights.tsv`, which is read only when
  HELIO_TEST_SHARD_INDEX/COUNT are set (build.sbt:235-248); an unsharded local `sbt testFull` does not read it, so it
  cannot be evidence for this diff. Instead I ran the real sharded code path: `sbt -J-Xmx3g --server` (nice -n 19)
  `Test/testGrouping` for HELIO_TEST_SHARD_INDEX=0..3, COUNT=4, with a session-only `set` override printing each
  group's suite names. All four exit 0 (TestShards.select verifies the whole partition before returning).
  Result: 835 defined suites (`show Test/definedTestNames`), shards 200/211/212/212, no duplicates, no missing,
  union == defined set exactly. Before (base tsv): computed with a Python LPT replica that I first validated as
  byte-identical to sbt's real after-assignment; sizes 208/208/209/210, exact partition. 630 suites change shard.
  Full per-suite before/after table:
  /home/matt/Development/helio/.concertino/runs/HEL-1926/evidence/.concertino/scratch/HEL-1926/eval1/shard-assignment-before-after.txt

Prune rewrite equivalence: on well-formed input it is equivalent. I checked the semantics by reading: old kept a link
when `dirname(readlink -f l) == cas_real` and printed the basename; new keeps a `readlink -f -z` output that starts
with `cas_real/` and has a non-empty remainder with no `/`. That is the same predicate for canonical paths. Unresolvable
links print nothing in both. The committed byte-identical keep/cas_drop/ac_drop dumps (CI-shaped fixture and the
real cache) and the 3.2 mutation (basename-only match goes red on the new selftest case) are sound evidence.

Issues:

1. **Fail-open on a find traversal error (error handling, destructive script)** —
   `scripts/ci-prune-sbt-cas.sh:53`:
   `{ find "$out" -type l -exec readlink -f -z -- {} + 2>/dev/null || true; } | ...`
   The `|| true` is needed because `readlink` exits 1 on a broken link, which makes `find -exec +` exit non-zero. But
   it also swallows find's own traversal errors, and `2>/dev/null` hides them. The base script, under
   `set -euo pipefail`, aborted on such an error and deleted nothing. Probe (report mode, scratch fixture: blob B
   referenced only by a link inside a `chmod 000` directory under OUT_DIR): base exits 1 with
   "find: ... Permission denied"; HEAD exits 0 and lists blob B in `cas_drop`, so prune mode would delete a referenced
   blob and the main save would store a broken entry. Evidence:
   /home/matt/Development/helio/.concertino/runs/HEL-1926/evidence/.concertino/scratch/HEL-1926/eval1/prune-fail-open-probe.txt
   This contradicts the spec delta's "exactly the same content" requirement and ci.yml:345-346 ("if the prune fails
   the entry must not be saved unpruned"; "a hard failure").

### Phase 3: UI Review — N/A

No UI-affecting files (no frontend/**, ApiRoutes.scala, schemas/**, openspec/specs/**).

### Overall: FAIL

### Change Requests

1. `scripts/ci-prune-sbt-cas.sh:53`: make only readlink's per-link failure tolerated, not find's. For example:
   `find "$out" -type l -exec sh -c 'readlink -f -z -- "$@" || true' sh {} + | tr '\0' '\n' | awk ... | sort -u >"$work/linked"`
   with no `|| true` on find and no `2>/dev/null`. I checked this candidate on a scratch copy: with the locked dir it
   exits 1 like the base script, and with the dir unlocked plus a broken link it exits 0 and keeps both blobs. Update
   the comment above the line to say why.
2. `scripts/ci-prune-sbt-cas.selftest.mjs`: add a case where the only link to a CAS blob sits in an unreadable
   subdirectory of OUT_DIR (`chmod 000`, restored in cleanup). Prune must exit non-zero and delete nothing. Skip the
   case when running as root, where permissions do not apply. Show it red against the current line 53, then green
   after CR 1, and add that to `evidence/prune-equivalence.txt`.

### Non-blocking Suggestions

- `scripts/ci-prune-sbt-cas.sh:54`: `awk -v prefix=...` processes backslash escapes, so a `cas_real` containing `\`
  would not match. CI paths never do, but `prefix = ENVIRON["CAS_PREFIX"]` would be exact.
- The regenerated tsv leaves 6 defined suites unknown to it (they get the median weight); 1 tsv entry names no current
  suite. Harmless; mention it in the PR.
- Task 3.3 must check the projection: the 16 min reasoning (~766 s worst leg) assumes the rewritten prune is fast on
  the runner. The PR canary's new `phases_ms` line is that measurement.
- ci.yml:319 hard-codes `matrix.shard == 3`. The comment ties it to the matrix list, which is acceptable because
  GitHub expressions have no arithmetic for `job-total - 1`.
