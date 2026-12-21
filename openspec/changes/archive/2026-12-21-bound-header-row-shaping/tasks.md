## 1. Red first

- [x] 1.1 Specs against the real shaping code, compiling on today's signatures and each failing there without exhausting memory, and each over ONE bound only (e.g. 1,001 columns under 700 rows): a header number just over the name limit (e.g. `1E+5000`), over 1,000 columns, a long string name, over 750,000 cells from empty rows, and over 16,777,216 header characters × rows with few cells (e.g. 20 names of 900 characters × 1,000 empty rows), and nine unique names sharing one `String.hashCode` (mixes of `Aa` and `BB`)
- [x] 1.2 Rows past the row limit are not built: an allocation measurement through a driver read with a small `maxRows` (today's code builds all of them)
- [x] 1.3 Log capture: a 200 non-JSON reply holding a fake token; the token is in the captured log (message and throwable) today
- [x] 1.4 Convert format: allocation measurement of a very wide uneven row under a narrow header
- [x] 1.5 `parseRowCap` / `parseMaxResponseBytes` on a large exponent (e.g. `1E+50000000`): allocation measurement
- [x] 1.6 Migration log: a legacy config that fails to decode and holds a fake token
- [x] 1.7 Save the raw red run as `red-run.txt` in the change directory and commit it with the specs before any implementation

## 2. Implementation

- [x] 2.1 `SourceReadLimits`: limits, messages, `isLimitError` prefixes, `integral` without expansion (D1, D4, D6)
- [x] 2.2 `RestRowShape` / `RestRootSelector`: checks in D3's order, bounded build, available count (D2), `VectorMap` rows; `JsonFlattener.leaves` dedupes in a hashed map (D3a)
- [x] 2.3 Driver read paths and `SourceRefreshPreviewOps` pass the row limit (D2); `RestApiConnectorDriver.scala` stays at or under 400 lines (it is at 396, so the bounded form lives in `RestRootSelector`)
- [x] 2.4 Log lines (D5), with a test that the migration still skips the bad row and goes on to the next; list every log call in `domain/connectors` and `services/sources` that passes a throwable, with a verdict, in `log-audit.md`
- [x] 2.5 `ConvertFormatStep.parseCsvRows` (D7)

## 3. Proof

- [x] 3.1 Boundary tests: exactly at each limit loads (eight same-hash names included); `2024`, `1E+3`, `2.50`, a long numeric scale, zero and negatives keep their text; a 100,000-row sheet and a 700-column sheet still load at the default row cap, as does a short wide sheet (900 columns × 500 rows) at a `rowCap` of 25,000, with the right `truncated` / `availableRowCount` / `observedRowCount`
- [x] 3.2 Route tests: create gives `fetchError`, refresh, infer and preview give 422, a run records the curated message naming the source, the connection test is unaffected; none is a 500; each message says what to do and holds no cell value or column name
- [x] 3.3 Measure shape + `detectMapPaths` + `jsRowToRow` + `inferSchemaFromRows` together, and allocation, for the admitted corners: 1,000 columns × 750 rows with short names; 30 × 25,000 with short names; 1,000 columns of 1,000-character names sharing a prefix × the most rows admitted; 750 columns × 1,000 rows with names of the longest length admitted, sharing a prefix; and both 1,000 × 750 and 750 × 1,000 with names in same-hash groups of 8. PASS: each under 2 s on one thread after warm-up, and the shaped rows' retained size under the 352 MB rows pool. On failure lower `MaxHeaderColumns` until it passes and update the specs. Record in `measurements.md`; keep one cheap guard test of the 1,000-column case (generous time limit)
- [x] 3.4 Convert format: messages and precedence unchanged (column count in the message, unterminated quote after an uneven row, quotes inside fields past the width, and the draft-preview budget error against the uneven-row error, compared with today's results over a table of inputs)
- [x] 3.5 Mutations: remove each limit check in turn and show its test fail; record in `mutations.md`
- [x] 3.6 Docs: connectors README (the row seam, the bounds, and that raising `rowCap` needs a refresh to widen the schema), the `rowShape` description in `schemas/sources/data-source.schema.json`, and the API contract skill where it describes `rowShape`
- [x] 3.7 Full backend suite in shards, plus the repo hooks

## 4. Evaluation 1 (cycle 2)

- [x] 4.1 Route guards through the real `ApiRoutes` (`HeaderRowLimitRoutesSpec`): create `201` with `fetchError`, refresh, preview, infer and run `422`, connection test `200`; each shown failable by a mutation in `mutations.md`
- [x] 4.2 README "Format and flattening" names the real seam (`bounded`, `read`, `rows`), matching the Google Sheets notes
- [x] 4.3 `BigQueryTypes.row`: `ListMap` to `VectorMap`, column order and values unchanged; red first (`BigQueryRowWidthSpec`, `red-run-2.txt`)
- [x] 4.4 Schema description names the same-hash bound; `log-audit.md` lists the two BigQuery log lines

## 5. BigQuery names that share a hash code (D8)

- [x] 5.1 Red on eedf1f9a4: nine same-hash top-level names; nine same-hash sub-field names in a record inside a record; through the driver's fetch and its inference
- [x] 5.2 The schema check in `BigQueryConnectorDriver.read`, sharing one same-hash helper and message with `RestRowShape`; message wording fits both callers
- [x] 5.3 Boundary (eight pass), a 10,000-column ordinary result still reads in order, status 422 mapping, and mutations (drop the check; check the top level only)
- [x] 5.4 `JsonFlattener.leaves` as a one-word change (`ListMap` to `HashMap`)
- [x] 5.5 Measure, do not fix: the cost of colliding keys in one object of a plain REST reply
