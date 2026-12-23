## Standing Constraints

- [C1] The row estimate is refitted only to a fresh measurement, with estimate/retained >= 1.10 on every shape at its highest reading; the 192 MB and 8 MiB limits never move. If 25,001 x 50 short columns still prices over 201,326,592 B at the margin, stop and report numbers (owner ruling, escalation 1).
- [C2] Owner ruling 2: heap-following refit at >= 1.10x; 8-character strings and nulls read 50 x 25,000; 9+ character strings and numbers stop with the total-size message; the PR states the boundary and that MaxLiveCells / MaxPostWalkCells can still stop some pipeline shapes.
- [C3] Design gate 5 conditions: T2 at 8,000 characters asserting first page < 8 MiB and priced total > 192 MB; BigQueryRowEstimateSpec examples re-expressed against an independent heap walk of the built row (property kept against that walk); long text priced by the plain string rule and its "200,000" wording corrected.

## 1. Red first

- [x] 1.1 Stub script that honours `maxResults` (shared helper in the test tree), compact JSON, 50 STRING columns of 8 characters (`r<5-digit row><2-digit col>`), plus the 9-character boundary shape (`r<5-digit row>c<2-digit col>`), both modes
- [x] 1.1b T1b: the 9-character boundary shape, both modes, total-size message (owner ruling 2); all fixtures exactly as design.md's test plan
- [x] 1.2 T1: 50 x 25,001 rows at row cap 25,000, both modes: 25,000 rows, truncated, every reply under 8 MiB, stub's 10,000-row page asserted over 8 MiB, data-request count printed
- [x] 1.3 T2: total limit across small sized pages (1 column of 8,000 characters, first page asserted < 8 MiB, row cap 25,000), both modes
- [x] 1.4 T3: 50 columns of 100 characters, 25,001 rows, both modes: total-size message (red on main with the page message)
- [x] 1.5 T4 (guard, labelled): one-row page over 8 MiB: page message, one data request
- [x] 1.6 T5 stub part: a default read (row cap 1,000) of more than 1,001 rows is one data request in query mode and in table mode at 50 columns (guard on main, labelled); a 66-column default table read takes more than one (stated)
- [x] 1.7 T6: budget-fit test (`schemaBytes + 25,001 x rowBytes` of the 50-short-column row < 201,326,592 B)
- [x] 1.8 Add the 50-column heap shapes to `BigQueryReadHeapSpec` and FREEZE fixtures and method; run `HELIO_MEASURE=1` at least 3 times on main; every run saved whole and counted, highest reading over all runs (508224618, heap-run-1..3.txt)
- [x] 1.9 Run the new and changed spec files whole on unchanged main code; save raw output with a plain redirect as `.txt` evidence
- [x] 1.10 Commit the red tests and red output before any implementation change

### Backend

- [x] 2.1 Add `bodyBytes` (defaulted -1) to `PageResponse`, set by `RestRequestIssuer` from the entity's length
- [x] 2.2 Add the pure page-size rule (D3) with `TargetPageBytes` from the issuer's default limit and `SeedCap = DefaultRowCap + 1`
- [x] 2.3 Keep the running bytes-per-row in `BigQueryReader` and use the rule at all four `maxResults` sites
- [x] 2.4 Pass `bodyBytes` through `BigQueryConnectorDriver`'s `issue` function
- [x] 2.5 Probe the long-text per-character anomaly (about 1.39 B/char retained) before fitting
- [x] 2.6a Refit `BigQueryRowEstimate` as the heap-following price of D5 (`HeapMargin = 1.10`), every shape >= 1.10 at its highest reading; stop rule per C1
- [x] 2.6 Trace the fetched rows after `fetchInUnit` (run path, rootClaim, pool) and report any later limit (D6)
- [x] 2.7 Update `backend/src/main/scala/com/helio/domain/connectors/README.md` paging and estimate notes

### Tests

- [x] 3.1 T5 unit spec of the page rule with exact sizes (seeds, zero-field schema, running maximum, clamps)
- [x] 3.2 CI margin guard with the recorded readings as named constants; remove the `RestRowEstimate` property per D5; live heap check to >= 1.10
- [x] 3.3 Write `measurements.md` (all readings, the fit, the margin per shape) in the change dir
- [x] 3.4 Green runs of every new and changed spec, page counts before/after
- [x] 3.5 Mutations from the design's list, each turning a named test red, raw output saved
- [x] 3.6 Run every BigQuery spec and the RestRequestIssuer / RestPagedFetch / RowCap specs whole, then the affected testFull shards
- [x] 3.7 Keep every file this change creates or grows under ~400 lines
