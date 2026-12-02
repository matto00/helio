## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 10cac2becf55877dd96f534b2d0d869d576df523 against live base c735dff76d6463209f274bb427ae9fd543f65db2
(`resolve-review-base.sh`, exit 0). Spawn-cwd guard: READY. CI-only change, so there is no UI review.

### What I verified (with evidence)

- **AC 1 (backend (0) no longer cancelled after a green test step).** From the diff (`git diff BASE...HEAD`):
  - ci.yml `timeout-minutes: 15 -> 16`, with the reason stated.
  - The hang-diagnostics selftest moved to `matrix.shard == 3` (matrix `[0, 1, 2, 3]`, confirmed via a yaml parse).
  - The prune link resolution is now batched.
  - The main-only prune and both saves are unchanged (`matrix.shard == 0`, no continue-on-error, ci.yml:345-368).
  - The PR canary still runs on every leg.

  Robustness check against `evidence/before-timings.txt`: suppose the prune rewrite brought no speedup at all. The worst
  measured legs would then be: PR shard 0 at 914 - 45 (selftest gone) = 869 s; PR shard 3 at 791 + 47 = 838 s; main
  shard 0 at 922 - 47 = 875 s. All of them are under 960 s. So the fix does not depend only on the rewrite's speedup.
  The 150 s headroom target does depend on it, and that is task 3.3's measurement.
- **The rewrite targets the real bottleneck.** I pulled the live CI log of PR run 46765543345, job 143065149240
  (`backend (0)`):
  - The prune took `seconds=141`.
  - Inputs: `cas total=1614 (520 MB)`, `ac total=19871 (80 MB)`, `backend/target/out 427M`.
  - The committed fixture's CAS is only 6.5 MB, but no phase other than link resolution scales with anything that
    could cost about 140 s on those inputs. `du` covers 1.6k + 20k files, `grep` covers 80 MB, and `find` makes a single
    walk.
  - The fixture's 27.5k link count is a disclosed assumption. Whatever the real count, the rewrite replaces 3 forks per
    link with one fork per ARG_MAX batch.
- **Prune equivalence (my own probe, not the committed one).** I built a scratch edge-case fixture with these inputs:
  - the cache reached through a symlink
  - relative and chained links, and a path with spaces
  - a link into `cas/sub/`
  - a dangling link to a CAS path
  - an ELOOP pair, followed by 3000 more links and a final link, to test batch continuation after a readlink failure
  - a link whose parent directory is missing
  - links to the CAS directory itself, to a non-CAS file and to a `./` path

  Results in report mode, the instrumented 05f5cf911 against HEAD: `keep` (6 lines), `cas_drop` (5) and `ac_drop` (4)
  are `cmp`-identical, and both exit 0. Link resolution took 5785 ms before and 65 ms after.

  05f5cf911 is additive-only against the base: `git diff c735dff76 05f5cf911 -- scripts/ci-prune-sbt-cas.sh` has 0
  removed lines. Scratch files are under `.concertino/scratch/HEL-1926/skeptic-final/`.
- **Fail-closed.** `node scripts/ci-prune-sbt-cas.selftest.mjs` passes on HEAD: 20 ok, exit 0. I then mutated line 56
  back to `{ find ... 2>/dev/null || true; }` and ran it with `PRUNE_SCRIPT=<mutant>`. Both unreadable-directory checks
  FAIL (exit 0, blob g deleted), and the run exits 1. So the test guards the exact defect. CI runs this selftest
  (ci.yml:165). `bash -n` is ok.
- **Shard rebalance.**
  - The regenerated tsv has 830 rows, no duplicates, no malformed rows, and weights from 1.0 to 230.0 s.
  - Exact partition is guaranteed at run time: `TestShards.verifyExactlyOnce` runs before any test, so a weights file
    can change balance but cannot drop a suite.
  - The evaluator's pasted sbt `Test/testGrouping` result for shards 0-3 shows 835 suites, union equal to the defined
    set, and no duplicates. I accept it because it is unambiguous and a weights-only change cannot break the
    partition. I did not re-run sbt.
  - The hold-out evaluation in `evidence/shard-packing.txt` shows the max load falling on all three held-out runs
    (720->645, 779->672, 653->573).
- **No CI guarantee weakened.** No test is dropped, the main save is unchanged, the canary still runs on every PR leg,
  and the selftest still runs once per run.
- **Red-first commit order.** Each commit's `git show --stat`:
  - 54a4e2c88 adds the evidence and the extraction script only.
  - 05f5cf911 adds instrumentation only.
  - 0c5be23a3 records the phase breakdown before the rewrite (5948992fb).
  - The workflow edit comes after all of these, in 8f44d7acb.
- **AC 2 (before/after durations in the PR).** The before timings are committed. The after timings are task 3.3, a
  delivery-time obligation per the brief.

### Verdict: CONFIRM

### Non-blocking notes
- Task 3.3 is load-bearing for the headroom claim, not for "no cancellation". On the PR's own run, read
  `phases_ms link_resolve` from every leg's canary and record the totals. If the prune is not much faster on the runner,
  re-plan per D3 instead of raising the timeout further.
- `ci-prune-sbt-cas.sh` `lap()` strips `.` from `$EPOCHREALTIME`. In a locale whose decimal separator is `,`, the
  arithmetic would fail at the first lap, before anything is deleted (fail-loud, not destructive). CI uses a C/UTF-8
  locale, so this is harmless there.
- `matrix.shard == 3` is coupled to the matrix list only by a comment. If the leg count changes, the selftest silently
  stops running. A future parity check could assert this.
- Carried from evaluation-1: 6 suites fall back to the median weight and the tsv has 1 stale entry. Mention both in
  the PR.
