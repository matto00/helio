- `backend/src/test/scala/com/helio/testsupport/RequestCpu.scala` — `BudgetMs`, `best` and `millis` removed; `Fraction = 0.8` and `belowHashedMap` (three back-to-back pairs of one HashMap of the names and the request, ratio printed even when the request's own assertion throws)
- `backend/src/test/scala/com/helio/api/routes/pipelines/DraftSaveSameHashSpec.scala` — 16,000-id probe moved to the baseline comparison, with a same-size refused warm-up request (D4)
- `backend/src/test/scala/com/helio/api/routes/pipelines/DraftPreviewSameHashSpec.scala` — step-config and frame-row probes moved to the baseline comparison
- `backend/src/test/scala/com/helio/api/routes/pipelines/ProposalSameHashRoutesSpec.scala` — analyze-proposal probe moved to the baseline comparison
- `backend/src/test/scala/com/helio/api/routes/pipelines/StepSameHashRoutesSpec.scala` — rename keys, rename targets, pipeline create and stored-config GET probes moved to the baseline comparison
- `backend/src/test/scala/com/helio/api/routes/sources/SourceSameHashRequestRoutesSpec.scala` — headers, parameters, static columns and schema edit probes moved to the baseline comparison
- `openspec/changes/same-hash-cpu-baseline/` — design, tasks, mutations.md, measurements.md and the raw R1, R2 and green runs (`.txt`)

No production code changed (`git diff` on `backend/src/main` is empty); every mutation was reverted.
