## Evaluation Report — Cycle 3 (evaluation-3.md)

Reviewed HEAD 145760bdb0dd5977134e4e4de4099448360fc886. The live-resolved base is cb5ad311503ffcb6d87c70278e95d960a504fad0 (origin/main, HEL-564).
Since cycle 2 there are two new commits: the merge 6376e5488 and 145760bdb, which changes only tests and openspec files.
My logs are in the main checkout under `.concertino/scratch/HEL-2234/eval1/`, in files named `c3-*`.

### Phase 1: Spec Review — PASS

Issues: none.

- The cycle-2 suggestions are now done:
  - Crowdedness is decided from the value-column names, as production does.
  - The full key order of a crowded row is asserted: `n.keys.toSeq shouldBe (cfg.index ++ names).distinct`. That means index fields first,
    then the value columns in group order, with a value column that shares an index field's name keeping the index field's position. This
    matches the MODIFIED delta's wording.
  - The task headings in tasks.md are fixed. `openspec validate --strict` now reports the change as valid, and `check:openspec` passes.
- Everything recorded in evaluations 1 and 2 still holds: the ticket's ACs, the owner ruling (no refusal or limit), constraints C1 and C2,
  and the MODIFIED delta copying the live requirement in full.

### Phase 2: Code Review — PASS

Issues: none blocking.

**The merge keeps both sides' behaviour, checked mechanically:**
- No file is changed by both sides. The files this branch changes (3d483a317..e76e19472) and the files HEL-564 changes
  (3d483a317..cb5ad3115) do not overlap.
- `git diff cb5ad3115 6376e5488` touches only this branch's own files, and its backend part is byte-identical to `git diff 3d483a317 e76e19472`
  (a diff of the two diffs is empty). So the merge tree is exactly main plus this branch's diff, with nothing dropped from either side.
- HEL-564's edits to `SourceReadLimits.scala` (the GCS limit marker, `objectClaimBytes`, the GCS row cap) and `PipelineRunService.scala`
  (a `gcs` driver parameter) do not touch `tooManySameHash`, `MaxSameHashNames` or the run path's row conversion.
- A search of `backend/src/main/scala/com/helio` for the `.map { case (k, v) => k -> anyToJsValue(v) }` / `encodeValue` row rebuild finds no
  hits. HEL-564's added lines bring in no new `anyToJsValue`, `VectorMap`, `groupBy`, `HashMap.from` or `.toMap` site, so the G1 site list is
  still complete after the merge.
- I ran HEL-564's 12 added or changed spec files together with `ValueKeyedDifferentialSpec`, `WideRowByteIdentitySpec`,
  `RowConversionSitesGuardSpec`, `LinkedNameMapSpec`, `RowColumnOrderSameHashSpec` and `WideRowRunSameHashSpec` on HEAD, with the lane DB
  (`c3-merge-specs.log`). Result: 18 suites, 150 tests, 0 failed, and the project-path lines name this worktree.
- **A full-suite run is not needed for this merge.** The tree is main plus an unchanged diff with no shared files. All 1349 suites were green
  on this branch's code in cycles 1 and 2, and main's own CI covers HEL-564. The specs where the two could interact (HEL-564's own and this
  branch's) are green together above.

**The narrowed `ValueKeyedDifferentialSpec` (lines 88-111):**
- A trial whose value-column names are not crowded still goes through `sameOutput`, which does exact `showRows` text equality.
- In a trial that has a crowded row, each row that is not crowded is still compared by exact `showRows` text. The whole sequence is also
  compared by `newRows shouldBe oldRows`.
- The `valueNames` are recomputed from the input with `ValueGroups`, independently of `PivotStep`'s output. So a production regression back
  to a `HashMap` fails the class check, and a change in key order fails the key-sequence check.
- The non-vacuity guard (`crowdedRows > 0`) is unchanged in kind and still depends only on the generated input.
- The file is 202 lines.

**The executor's targeted green run is real.** `green-after-merge-run.txt` is whole runner output. It has the sbt banner, both project-path
lines naming this worktree, 42 suite headers, 210 `MEASURED` lines, and "Suites: completed 42 ... Tests: succeeded 316, failed 0".

**Hooks.** check:openspec, scala-quality, spec-structure, repo-integrity, format:check, test-temp-dir-hygiene and typecheck all exit 0.
Lint errors are still only in the gitignored rendered `scripts/concertino/` files. The commit message says it was committed with `-n`.

**Timing risk, P6 (`InsightContextBuilder.pack`).** I ran `WideRowConsumersSameHashSpec` three more times by itself (`c3-p-run1..3.log`;
all 12 tests passed each time). The ratios were 0.09, 0.12 and 0.13 against an allowance of 0.25. The steady-state same-hash pack cost
40-60 ms, against 30-40 ms for the ordinary control and a baseline of about 470-500 ms.
- **No real cost remains on this path.** The same-hash run costs about 1.5 times the ordinary one: the tree-bin `compareTo` log factor plus
  the `tooManySameHash` pass. HEL-564 changes no file on this path, so the executor's 0.19 (120 ms against a 640 ms baseline) was a noisy run.
- **The noise comes from warm-up.** In all three of my runs, timed run 1 of the same-hash probe cost 250-280 ms, while runs 2 and 3 were
  40-110 ms. The probe warms up with `insightPack(plain.take(2000))`, which never takes the crowded `LinkedNameMap` branch, so the first
  timed run carries the JIT cost of that branch. The assertion takes the minimum of three runs, so it passes as long as one of runs 2 or 3 is
  clean.
- **Verdict on P6: a low CI flake risk, not a finding.** The worst observed ratio, 0.19, still leaves 24% headroom below 0.25, and the
  baseline is measured in the same run, which cancels a uniformly slower machine. A cheap hardening step is in the suggestions below.
- **R1 has less headroom than P6.** Across cycles R1 measured 0.47, 0.56 and 0.57 against an allowance of 0.8. In this cycle's run its
  ordinary control measured 0.53, where it had been 0.25-0.28; the control is also asserted at 0.8. On CI, the R1 control may come closer to
  0.8 than any unit probe does. That is not likely enough to block, but the PR should name it.

### Phase 3: UI Review — N/A

There is no UI-affecting change. Cycle 3 changes only tests and openspec files, and the merged HEL-564 code is main's own.

### Overall: PASS

### Non-blocking Suggestions

- **P6 warm-up.** Warm up with crowded names at the warm-up size, for example `insightPack(same.take(2000))` before the timed block, so the
  `LinkedNameMap` branch is compiled before the first timed run. P1 and the other crowded-branch probes warm up with plain names in the same
  way and would benefit from the same change. This is test-only and changes no allowance.
- **R1 headroom.** If R1 or its control is ever red on CI, the first thing to do is not to widen the allowance. Warm up with a same-hash run
  as well, and make the warm-up a full run of the same size, which it already is. R1 is also a candidate to note in the PR next to the known
  timing-sensitive specs.
- Carried from earlier cycles: the PR should name the out-of-scope `DataSourceWriteBackOps:141` `.toMap`.
