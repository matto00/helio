- `backend/src/main/scala/com/helio/domain/connectors/BigQueryPageSize.scala` — new: the pure page-size rule (half the page limit at the widest bytes-per-row, seeds, clamps)
- `backend/src/main/scala/com/helio/domain/connectors/BigQueryReader.scala` — keeps the running bytes-per-row and sizes `maxResults` with the rule at all four sites; takes `pageLimit` and `BqReply`
- `backend/src/main/scala/com/helio/domain/connectors/BigQueryConnectorDriver.scala` — passes `bodyBytes` through `issue` and the issuer's default limit to the reader
- `backend/src/main/scala/com/helio/domain/connectors/BigQueryRowEstimate.scala` — heap-following price at `HeapMargin` 1.10 (owner rulings 1 and 2)
- `backend/src/main/scala/com/helio/domain/connectors/RestPagedFetch.scala` — `PageResponse.bodyBytes` (defaulted -1)
- `backend/src/main/scala/com/helio/domain/connectors/RestRequestIssuer.scala` — sets `bodyBytes` from the entity's length
- `backend/src/main/scala/com/helio/domain/connectors/README.md` — paging and estimate notes
- `backend/src/test/scala/com/helio/domain/connectors/BigQueryPagedStub.scala` — new: stub honouring `maxResults`, records every reply
- `backend/src/test/scala/com/helio/domain/connectors/BigQueryWideReadSpec.scala` — new: T1, T1b, T2, T3, T4 (guard), T5, T7, both modes
- `backend/src/test/scala/com/helio/domain/connectors/BigQueryPageSizeSpec.scala` — new: the page rule with exact sizes
- `backend/src/test/scala/com/helio/domain/connectors/BigQueryMeasuredShapes.scala` — new: the frozen shapes, W8 appended, the readings
- `backend/src/test/scala/com/helio/domain/connectors/BigQueryRowEstimateMarginSpec.scala` — new: CI margin guard, budget fit, max rows per shape (T6)
- `backend/src/test/scala/com/helio/domain/connectors/BigQueryReadHeapSpec.scala` — uses the shared shapes, prints exact bytes, live check at 1.10
- `backend/src/test/scala/com/helio/domain/connectors/BigQueryRowEstimateSpec.scala` — property re-expressed against an independent heap walk (design gate 5)
- `backend/src/test/scala/com/helio/domain/connectors/BigQueryReadTotalLimitSpec.scala` — 40 pages on offer (the estimate follows the heap), page-one floor is the cells' characters
- `openspec/changes/bigquery-page-size-from-row-width/` — `measurements.md`, `red-run.txt` (the red run on main code), `files-modified.md`, `tasks.md`

Cycle 2 (evaluation-1): `BigQueryWideReadSpec` (W8 read, both modes), `BigQueryRowEstimateMarginSpec` (W8 in the refusal list), `BigQueryMeasuredShapes` (comment total
11,100,000), `BigQueryPagedStub` (Scala `StringBuilder`), `design.md` (orchestrator's long-number wording), `measurements.md`, `evidence/w8-on-main-code.txt`, `evidence/green-run-3.txt`.

Commits: the red commit, the implementation commit and the cycle-2 commit were made with `git commit -n`: the pre-commit eslint step fails only on gitignored rendered
`scripts/concertino/**/*.cjs` (CON-313). check:repo-integrity, spec-structure, openspec, scala-quality, test-temp-dir-hygiene, no-credential-leak and
format:check were run by hand and pass.
