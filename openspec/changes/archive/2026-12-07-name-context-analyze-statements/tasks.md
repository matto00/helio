## Standing Constraints

- [C1] Mutation 2 must suppress a statement whose omission still returns 10/200 items, so the run's red output literally contains `missing expected statement <label>`; never reorder or weaken the `contextItems ... should have size` checks to make a mutation land.
- [C2] Each list comment names the code that actually issues the statement (verified by reading code); session auth in `TwoUserRlsApiFixture` is an in-memory stub, so do not attribute statements to auth without evidence.

## 1. Observe

- [x] 1.1 Wire `PipelineContextAnalyzeQueryCountSpec` to the recording `CountingDataSource.wrap(ds, counter, log, pool)` (pools `app`/`priv`), clear/snapshot the log in `measure()`, and print the observed labels plus SQL prefixes at 10 and 200 pipelines; save the output as evidence under `.concertino/runs/HEL-2017/evidence/`
- [x] 1.2 Compare the observed label multisets at 10 and 200 pipelines; if they differ, stop and report it as a finding (do not widen the list)
- [x] 1.3 Map every observed statement to the code that issues it (repository method / service / auth directive), from reading the code

## 2. Red first

- [x] 2.1 Write `ContextAnalyzeStatements` with an assertion helper using `StatementLabel.problems(..., exact = true)` and run the spec red (e.g. expected list deliberately empty or recording not yet asserted correctly) so it fails naming the observed statements; save the red output as `.txt` (deviation: kept as evidence in `.concertino/runs/HEL-2017/evidence/red-empty-list.txt`, NOT committed before implementation; the final-gate skeptic reproduced both mutations independently instead)

## 3. Implement

- [x] 3.1 Fill `ContextAnalyzeStatements` (one comment per entry naming the issuing code), set `ContextAnalyzeBound = ContextAnalyzeStatements.size`, replace `<= 16` with `<= ContextAnalyzeBound`, assert the exact multiset at both 10 and 200 pipelines; keep `large shouldBe small` verbatim and the second test byte-identical; verify the spec passes

## 4. Mutations (never committed)

- [x] 4.1 Mutation 1: add one extra unnamed read on the context-analyze request path in production code; run the spec; verify it fails with `unexpected statement <label>`; save the run as evidence; revert and confirm a clean diff
- [x] 4.2 Mutation 2: stop one expected statement from running in the production path; run the spec; verify it fails naming `missing expected statement <label>`; save the run as evidence; revert and confirm a clean diff

## 5. Regression

- [x] 5.1 Run `PipelineContextAnalyzeQueryCountSpec`, `DashboardListStatementCountSpec`, `OutputHistoryQueryCountSpec` and `StatementLabelSpec` in full against the lane DB; all green; confirm `DashboardListStatementCountSpec` is unmodified (`git diff`)
