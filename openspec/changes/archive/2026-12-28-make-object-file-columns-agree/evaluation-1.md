## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit: 323220b689cc7b4df335df05a527bcd959e118d5, base cc598434ddae4476f099b5a32777c0873aac0084 (resolved live).

### Phase 1: Spec Review — PASS
Issues: none.

- **AC1, schema has every column a run has, or says so.** One-file create, `/infer`, refresh and preview take `storedRowCap(plan.rowCap)` rows, the
  count a run takes (`ObjectStorageDriverCore.withFileRows`, `fetchInUnit`). My own probe (GCS, through the real service, cap 120, files of
  119, 120, 121 and 150 rows, each as JSON, NDJSON, CSV and Parquet, with a type, column or null that changes in row 121): in all 16 cases
  infer, preview and run list the same columns, the inferred types never see row 121, and both notices are present at 121 and 150 and
  absent at 119 and 120, exactly when the run reports truncation. The probe was temporary and is removed; output in scratch `eval-probe.txt`.
- **AC2, other modes.** Prefix, pattern and newest are guarded for JSON; `format-table.md` says plainly which cells rest on reading the code.
- **AC3, cost measured and bounded.** Verified below. The one miss (all-date file, +1.03 s) is recorded as the driver's ruling, not the owner's.
- **AC4, refusal text.** `git grep` of every "root selector" text and every use of the four shared constants: create, infer, refresh, preview, union
  and run of `gcs`/`s3` all pass through `FileSourceMessages.of`. The only text such a source can still reach that names the selector is
  `SchemaReadLimits.TooWideMessage` (lists of several sources together), which says "a REST or webhook source can set a root selector".
- **Constraints C1 to C6 honoured.** No limit, flag, migration or extra request; SourceConfigs, DataSourceWriteOps, DataSourceService and
  SourceConfigEditService untouched; largest touched source file 398 lines. `openspec validate --strict` passes.

### Phase 2: Code Review — PASS
Issues: none blocking.

**Gates (one run per code version).** `gate-run.sh check` answers REUSE for `full-0` to `full-5` on this code (run by the executor at 1997cc659; only
`openspec/changes` differs since). All 12 records match their logs by sha256, and all are exit 0. The six shards total 16,673 tests, 0 failed, 0 aborted,
27 canceled. Commit-hook logs show lint, Prettier, Scala quality and the other checks passing; three commits were reports-only.
Spot check of my own, recorded as `eval-spot`: text-skip, union rows, reply column cap and S3 preview specs, 52 passed.

**D7.** Correct by reading: `join(StringType, x)` is string for every `x`, and presence is still counted. The test's reference types each value alone
and joins them, so it does not use the changed fold (it shares `leaves`, `join` and the per-value typing, which D7 does not change). A deliberate
fault the executor had not tried (skip without counting presence) turned both cases red; it is reverted.

**Evidence.** The committed measurement and red files are byte-identical to the scratch originals; the figures in `measurements.md` match them, and so
does the rows table (`red-task1.txt`: 100/100/100/150/100 and 100/100/100/120/100). D3 lines 2 and 3 hold on those figures.

**Test time.** From the suite's reports, the new cases add about 11 s of single-worker time: GCS about 5.3 s, S3 about 4.7 s, patch set 0.8 s, text skip
0.24 s. Of that, 7.9 s is the two Parquet cases on two vendors (a child JVM per read). No browser test was added.

### Phase 3: UI Review — N/A
Nothing under `frontend/` changed. The `schemas/` change is one description string, no response field or status changed, both source kinds are behind flags
that are off, and the notice uses the existing field that both forms already show. A browser run could show nothing this diff affects. No servers started.

### Overall: PASS

### Non-blocking Suggestions
- `ObjectRowWindowBehaviours`: put the MAP column into the same Parquet file as the null/whole columns. One case instead of two gives the same
  proof and saves about 4 s of the 11 s.
- "the rows a one-object source reads" (two cases) mostly repeats the late-column and cap-121 cases; it was wanted for the before/after table. It costs
  0.27 s in all, so keep or drop.
- `SourceSchemaModels.scala:19`: the comment on `readNotice` still says "of a multi-object read"; it now covers one file too.
- `evidence/faults/fault-10-not-a-limit-error.patch` no longer applies, because a later commit restored a space on that line. The other ten apply.
- Live buckets were not tested; the PR text must say so, as `changed-files.md` does.
