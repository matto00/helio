## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD d8f5cd794360ad8fe6ae9d74d32b9a1ab4e45104 plus the untracked change directory.

### What I verified (with evidence)

- **Read paths (Context, D2): true.** Every `header_row` read passes `RestRootSelector.rows`: `RestApiConnectorDriver.scala:210`
  (inference), `:281` (unpaged run), `:324` (paged), `SourceRefreshPreviewOps.scala:96` (preview). `:381` (ephemeral) passes no
  `rowShape`. `testConnection` never parses. New writes refuse `rowShape` with `pagination`.
- **D3 length formula: correct** against `toPlainString` for each sign, scale and zero case I worked by hand.
- **D4: correct.** `SourceReadRefusal` maps `isLimitError` texts to 422 with no route change.
- **D6: correct.** On JDK 21 and Scala 2.13.15, `isValidInt`/`isValidLong` answer without expansion for `1E+1500000000`,
  `1E-1500000000`, `1E+2147483647`, and accept `1.0`, `1E+3` (run). `SourceReadLimits.integral` is the only `toBigInt` in main
  code. `CsvRowParser` already stops at the header's width.
- **D5: correct for the two lines named.** `decodeRest`'s "malformed" texts are fixed strings, so migration line 149 is safe.
- **D7: correct about today's parser** (scan to the end, precedence, quote only at a field's start).
- `openspec validate --strict` passes. The MODIFIED Sheets requirement keeps the base text.
- **Probe of the admitted worst case.** I compiled today's `RestRowShape` and `JsonFlattener` unchanged and fed them inputs that
  pass every limit in D1 (empty rows; `-Xmx3g`; two runs each):

  | input within the planned limits | reply size | shape | detectMapPaths | leaves |
  | --- | --- | --- | --- | --- |
  | 1,000 cols x 750 rows, short names | 9 KB | 0.8-1.1 s | 0.8-1.0 s | 1.1-1.6 s |
  | 1,000 cols x 750 rows, 1,000-char names sharing a prefix | 1.0 MB | 6.5-9.3 s | 5.4-9.0 s | 6.6-6.9 s |
  | 30 cols x 25,000 rows, short names | 75 KB | 0.04 s | 0.3 s | 0.1 s |

  | input within the planned limits | reply | all rows as JSON text |
  | --- | --- | --- |
  | 30 cols x 25,000 rows, 1,000-char names | 105 KB | 756 MB |
  | 750 cols x 1,000 rows, 1,000-char names | 755 KB | 756 MB |

### Verdict: REFUTE

The structure (check first, build only the capped rows, report the true count, reuse the limit-error mapping) is sound. Two
points must be settled in the artifacts before execution.

### Change Requests

1. **D1 / D3 / source-read-limits spec: bound header text x rows, not only each name and the cell count.** Column names repeat
   in every row's JSON, and the three planned limits still admit about 750 MB of it from a 105 KB reply (table above). The run
   guards do not catch it: `RunLimits.MaxRowRenderChars` (2,000,000) is per row, and the live-cell and rows-pool
   (`RestRowEstimate`, 36 B per key) prices ignore key length. The snapshot write is batched, so it stores the text, and
   `PanelCapabilityService.rowCountOf` (line 50) then loads and parses every stored row through `listRows` with no limit, on a
   1,536 MB heap. That is this ticket's defect ("a small response can make the backend run out of memory") one step later. (I
   established the stored-rows part by reading the code, not by running a pipeline.)
   Required: add a checked bound on total name characters x rows to build, as a limit error, with its number justified against a
   real sheet (for example 30 form questions of 100 characters x 25,000 rows is 75 MB of names). Or lower `MaxHeaderNameChars` and
   show the resulting product is safe. Add the spec scenario, the red test (task 1.1), the boundary test (3.1) and the mutation (3.5).

2. **D1 / task 3.3: close the CPU hazard the plan itself names.** D1 gives quadratic `ListMap` cost as the reason for 1,000
   columns, then leaves it to a measurement with no pass condition. The planned limits still allow about 20 s of CPU per read
   from a 1 MB reply and about 3 s from a 9 KB one. Required:
   - Use an insertion-ordered map with hashed lookup for the shaped row (the repo already backs a `JsObject` with `VectorMap` in
     `RowColumnOrder`), or state another remedy. `ListMap` also makes `JsonFlattener.detectMapPaths` quadratic in columns.
     `JsonFlattener.leaves` folds into its own `ListMap`, so say whether that is changed too or what it costs under the new bounds.
   - Give task 3.3 a numeric pass condition and what to do on failure, include long names sharing a prefix (not only short ones),
     and measure shape + `detectMapPaths` + `leaves`, not shaping alone.

3. **D7 / task 3.4: remove the contradiction on the draft-preview budget.** D7 says precedence stays "budget check, first uneven
   row", then allows the budget result to change with "state the choice in a test"; task 3.4 says precedence is unchanged. Two
   implementers would do different things. Pick one. Exact preservation is cheap: `jsonLengthLowerBound` needs only the row
   count and the total field characters, both of which the scan can count without storing.

### Non-blocking notes

- D5 says other connector log calls carry "transport or driver errors, not a parsed body". `PdfTextSupport.scala:49` logs a PDF
  parser exception for an uploaded or fetched file. It is in `services/sources`, so make sure task 2.4's list covers that package.
- The cell budget refuses 31+ columns at `rowCap` 25,000, where a default-limit read of about 1M small cells loads today. That is
  acceptable for an unreleased feature, but Risks lists only the 1,000-column case. Add it.
- Raising `rowCap` does not refresh the schema (`RestShaping` omits it), so a type seen only past the old cap stays wrong until
  the owner refreshes. D2 accepts this; put it in the README text of task 3.6.
- `tasks.md` ends with an empty "Standing Constraints" heading. Fill it or drop it.
