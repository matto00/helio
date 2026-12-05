## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD 6240a6653fe36b89fd2c6c1997906a909c322ebd (planning artifacts in the worktree; uncommitted).

### What I verified (with evidence)

- **Sample completeness.** `gh run list --workflow ci.yml --branch main --event push --limit 70` (saved to
  `.concertino/scratch/HEL-1936/skeptic-runlist.txt`): 0bccee9cf is run 46797986177; the 45 runs created after it are
  44 `completed success` and 1 `in_progress` (47501717636, attempt 2). `comm` of the completed IDs against the run IDs
  in `main-timings-raw.txt` is empty except the in-progress run. Sample is complete for the planning read.
  47501717636's attempt-1 backend legs did finish (attempt 2 re-ran only e2e (3)); their test steps are 564/402/538/607 s,
  so when it joins at execution time the worst case stays 622 s.
- **Per-shard figures** recomputed from the raw file: shard 0 n=46 min 304 median 398.5 p90 529 max 611; shard 1 n=45
  min 278 median 395 p90 498 max 622; shard 2 n=44 min 274 median 401 p90 508 max 614; shard 3 n=44 min 277 median 422
  p90 501 max 592. Worst pre 106 s (47072036365 backend (3), selftest leg), worst post 31 s (47475184120 backend (0)).
  Matches design.md except shard 0 median (design says 400; even-n median is 398.5, nit).
- **Rerun rule.** The three `att=2` rows (47268595666 b(0), 47073482806 b(1), 47023137883 b(0)) each follow an
  `att=1 concl=failure` row at test=393/460/415 s, i.e. test failures, not deadline stops. The extraction script dedupes
  by (job name, started_at, completed_at) per run, so carried-over records are dropped and re-executed legs counted.
  D1's counting rule matches the script and is sound.
- **Deadline mechanics** (`scripts/ci-sbt.sh:49-89`, `scripts/lib/ci-sbt-diag.sh:15-19,118-128`): deadline polled at
  0.2 s against whole-second `SECONDS`; capture budget 25 s "+ <1 s"; stop group = TERM, up to 5 s, KILL; then
  `sleep 1`. Real worst ≈ deadline + ~33 s, not +30 s. At 720: ≈ 753 s < 780 s step bound. Job paths: 106 + 753 + 31 =
  890 < 960; 106 + 780 + 31 = 917 < 960. D4's conclusion holds; its arithmetic undercounts by ~3 s (non-blocking).
- **Threshold self-consistency.** 720 − 622 = 98 s, 98/720 = 13.6 %; the 630 s stop rule is exactly the 90 s / 12.5 %
  boundary at 720. Consistent.
- **Live 660 references** (grep excluding archives): only `.github/workflows/ci.yml:228,329,330,336,349`; ci.yml is 962
  lines. D4's edit list is complete.
- **D2 feasibility.** Shard-0 step lists for 47510283000 / 47475184120 show the main-only prune ran (1 s, 3 s) and the
  compile save (5 s, 11 s); 47468339435 skipped it (exact hit). Feasible as designed.
- **D6 premise — probed, and it is wrong.** Built a de_DE.UTF-8 locale with `localedef` into
  `.concertino/scratch/HEL-1936/skeptic-locale/` (no root, no system path). Under `LOCPATH=... LC_ALL=de_DE.UTF-8`,
  bash 5.3 prints `EPOCHREALTIME=1796491248,245846`; `${EPOCHREALTIME/./}` keeps the comma, and bash arithmetic
  evaluates the variable's value as a comma expression, yielding only the microseconds part. Running the unchanged
  `scripts/ci-prune-sbt-cas.sh` under that locale with `bash -x` shows `phases=' size_before=3ms link_resolve=2ms'` —
  no error. Isolated repro: `now="1733390001,000123"; prev="1733390000,999999"; echo $(( (now - prev) / 1000 ))` prints
  `-999` with exit 0 under `set -euo pipefail`. So the defect is silently wrong lap values, and ONLY when a lap crosses a
  whole-second boundary; a sub-second fixture run is correct almost every time.
- **Locales.** `locale -a` here: C, C.utf8, en_US.utf8, POSIX — no comma-decimal locale installed, but
  `/usr/bin/localedef` and `/usr/share/i18n/locales/de_DE` exist.
- **Weights tooling** (`gen-test-suite-weights.py`, `extract-fresh-junit.py`, `TestShards.scala`): generator adds a flat
  `+1.0` per suite and writes its own header. The current tsv header (lines 3-8) records that waves 4b-4f set rows to
  "fresh JUnit time + max(1.0, locally measured per-class beforeAll setup)"; e.g.
  `archive/2026-12-03-split-infrastructure-test-files/evidence/ci-weights-refresh.txt` lists setups of 1.2-2.8 s.
  Unknown suites get the median of ALL rows (stale rows included). 949 rows, sum 2772 s.
- **Existing spec** `openspec/specs/backend-ci-test-execution/spec.md:95-109` ("Backend shard packing weights reflect
  current suites", scenario "the heaviest leg has headroom") requires that a weights regeneration state a headroom
  budget for the heaviest predicted leg plus compile time in the change's design, and that a real CI run show every
  leg inside the in-step deadline.
- **D7 wiring.** `check:ci-complete-needs` runs from `.husky/pre-commit:14` (so chaining into it would touch a hook
  script, D9); `check:ci-sbt-guard` / its selftest run only in `ci.yml:70-71`, a CI-only route that grows nothing.
  Wireable as designed.

### Verdict: REFUTE

### Change Requests

1. **D6 rests on a false premise and its red test is not red-first.** The old script does not "fail at the first lap";
   it silently reports wrong `phases_ms` values, and only when a lap crosses a second boundary (evidence above). A
   comma-locale run of the existing fixture will pass on the old script almost every time, so the D6 statement "the case
   FAILS on the old script" will not hold and C12's red evidence cannot be produced as specified. Revise D6 (and the
   proposal's wording) to: (a) state the real defect; (b) specify a deterministic assertion and a way to force a
   second-boundary crossing — e.g. a `PATH` shim that makes one phase (such as `du`) sleep > 1 s, then assert that
   phase's `phases_ms` value is >= 1000 (old script: always in (-1000, 1000)); and (c) obtain the comma locale
   hermetically via `localedef -i de_DE -f UTF-8 <tmpdir>` + `LOCPATH`, falling back to an explicit SKIP only when
   `localedef` or the locale source is missing — so the case does not SKIP on this machine (it will today: no
   comma-decimal locale installed). State whether CI's runner (where `selftest:ci-prune-sbt-cas` runs, `ci.yml:171`) has
   `localedef` and the de_DE source.
2. **D5 does not decide the setup term.** Running `gen-test-suite-weights.py` replaces every row's setup term with a
   flat +1.0, discarding the measured per-class `beforeAll` setup (up to ~2.8 s) that waves 4b-4f put into ~140 rows,
   and the generator rewrites the header, dropping lines 2-8 that document that rule — while D5 then tells future
   waves to follow "the per-wave refresh rule the file header documents". Decide explicitly: either accept flat +1.0
   (and say what is lost, and where the refresh rule is documented once the header is regenerated), or carry
   `max(1.0, measured setup)` forward for the rows that have it (from the archived evidence), with the exact method.
3. **D5 has no pass/fail criterion for the new partition, and the existing spec requires one.** Regenerated weights
   change the LPT assignment, so the 622 s measured worst no longer bounds the new partition; D4's headroom claim
   applies to the old one. Add to D5/tasks: (a) the headroom budget required by `backend-ci-test-execution`
   "the heaviest leg has headroom" (predicted heaviest leg plus measured compile time, stated as a number); (b) a
   condition comparing before and after partitions under the SAME (new) weights — the after max-leg predicted sum must
   not exceed the before max-leg sum (or say what happens if it does); (c) make task 5.2 a pass condition ("every PR
   backend leg's test step finishes inside the 720 s deadline"), not only a record.
4. **D3's rationale cites wrong figures.** "The worst observed exceeds the shard's p90 by about 90-100 s" — the measured
   gaps are 82 / 124 / 106 / 91 s (shards 0-3). Correct the figures, and either justify a 90 s floor against shard 1's
   124 s worst-over-p90 gap or state why that gap does not set the floor. (Note the step bound physically caps the
   deadline near 747 s, so the most headroom available over 622 s is ~125 s.)

### Non-blocking notes

- D4 arithmetic: use ~+33 s (25 s capture budget plus up to 1 s, 5 s stop grace, `sleep 1` after the stop, 0.2 s polling
  and whole-second `SECONDS`) rather than +30 s; the "cap at 750 s" is really ~747 s. The conclusion is unchanged.
- Pre-step figures come from main runs only; a PR leg also runs the PR prune canary before the test step. Sample a few
  recent PR runs' pre-steps, or state that the canary is fast since HEL-1926 (it is the PR deadline-stop path that
  uses the 960 s margin).
- D7: also wire the new check's selftest into CI, not only the check. Chaining onto a CI-only script such as
  `check:ci-sbt-guard` (`ci.yml:70-71`) avoids the hook and D9.
- Verdict wording: after the raise, the design's own threshold is met (98 s / 13.6 %), but the flake entry is kept.
  The AC allows that. The PR should give the driver an explicit statement about the entry for the 720 s deadline,
  so it is not reopened from the 660 s analysis.
- Shard 0's median is 398.5, not 400.
- 47501717636 will join the sample at execution time (test steps 564/402/538/607 s); it does not change the worst case.
