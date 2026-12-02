## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD 10cac2becf55877dd96f534b2d0d869d576df523 (one new commit, 10cac2bec, since cycle 1's 33ba21433); base
c735dff76 (resolve-review-base.sh, live). Cycle 1 findings not touched by this commit (commit order, shard partition,
CI guarantees, 16 min reasoning) stand as recorded in evaluation-1.md; the commit changes only the prune script, its
selftest and evidence.

### Phase 1: Spec Review — PASS
Issues: none. The spec delta's "keep and drop exactly the same content" now holds on the find-error input too (the
script fails closed again, like the base). Task 3.3 (after-timings from the PR's CI run) remains deliberately deferred
and is not a FAIL reason.

### Phase 2: Code Review — PASS

CR 1 (fail-closed) — `scripts/ci-prune-sbt-cas.sh:56`: `find "$out" -type l -exec sh -c 'readlink -f -z -- "$@" || true' sh {} + | ...`
with no outer `|| true` and no `2>/dev/null`. Verified by me:
- My cycle-1 probe, rerun against HEAD in PRUNE mode (scratch fixture: blob B linked only from a `chmod 000` dir, plus
  a broken link elsewhere): `find: ... Permission denied`, exit 1, both blobs still present. With the dir readable:
  exit 0, kept=2 dropped=0 (a broken link is still tolerated).
- Selftest `npm run selftest:ci-prune-sbt-cas` on HEAD: all checks passed.
- Selftest with `PRUNE_SCRIPT` = the cycle-1 script (33ba21433): the 2 new checks FAIL (exit 0, blob g deleted) — red.
- Selftest with a mutant of HEAD re-adding `{ ... || true; }` around find: the same 2 checks FAIL — the test guards
  the exact defect.

CR 1 non-blocking (ENVIRON prefix): applied (`PREFIX=... awk ... ENVIRON["PREFIX"]`).

Equivalence still holds (my runs, report mode, `PRUNE_SBT_CAS_DUMP_DIR`):
- CI-shaped fixture (`evidence/make-prune-fixture.py DIR 25000`; cas 1599 / ac 19488): instrumented 05f5cf911 vs HEAD
  `keep` (1562), `cas_drop` (37), `ac_drop` (10) byte-identical; link_resolve 55831 ms -> 739 ms (57 s -> 1 s).
- Real `~/.cache/sbt` (report mode only, read-only) with this worktree's compile output: `keep` (54), `cas_drop`
  (23899), `ac_drop` (49074) byte-identical.

CR 2 (selftest case) — `scripts/ci-prune-sbt-cas.selftest.mjs:154-181`: only link in an unreadable dir, asserts
non-zero exit and nothing deleted (5 cas / 5 ac), skipped as root, permissions restored in `finally`. Red/green recorded
in `evidence/prune-equivalence.txt` (cycle 2 section) and reproduced independently above.

Gates (fresh, in WORKTREE_PATH): prune selftest pass; `bash -n` ok; prettier clean on changed files; eslint
`--max-warnings=0` clean on the selftest; `check:precommit-ci-parity` OK. Cycle 1's ci-sbt selftest, parity selftest
and sharded `Test/testGrouping` partition check are unaffected by this commit (no workflow, weights or ci-sbt change).

### Phase 3: UI Review — N/A
No UI-affecting files.

### Overall: PASS

### Non-blocking Suggestions
- Task 3.3: confirm on the PR's canary that `phases_ms link_resolve` is small on the runner and every leg meets the
  D3 headroom; that is the measurement the 16 min projection rests on.
- Carried from cycle 1: mention in the PR that the regenerated tsv leaves 6 current suites at the median weight and
  holds 1 stale entry.
