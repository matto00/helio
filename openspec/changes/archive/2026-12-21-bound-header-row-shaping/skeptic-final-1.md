## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `79df4a7a4213ed6502c2ac03a141937e78a89c0e` against the live base origin/main `c4752535723f43631d372a0e052f1965a4f422f5` (branch is up to date
with it). Backend only, so no UI review.

### What I verified (with evidence)

**Acceptance criteria**

| AC | Evidence |
| --- | --- |
| 1. Long header number refused before expansion | `RestRowShape.name` checks `plainLength` first. My probe: `plainLength` equals `toPlainString.length` on 200,000 random numbers of both signs, scales -60 to 59, and does not overflow at `1E+2147483647`. `2024` and `1E+3` keep their text (`RestRowShapeBoundarySpec`) |
| 2. Columns, name length, cells bounded before rows | `RestRowShape.bounded` runs before the first `shaped` call. Column count is checked first: a header of 2,500,000 cells is refused in 0 ms |
| 3. Rows past the limit not built | `iterator.take(toBuild)`. A one-column reply of 2,500,000 rows at cap 1,000 allocated 1 MB in all |
| 4. Each limit has a test that fails without it | See "Mutations" |
| 5. Create, preview, refresh, test, run: curated error, no 500 | `GoogleSheetsSourceFlowSpec` and `HeaderRowLimitRoutesSpec` pass: 422 on refresh, preview, infer and run; 201 with `fetchError` on create; the connection test is unaffected |
| 6. Non-JSON reply not logged | `RestRequestIssuer.decode` logs class and byte length, no throwable; the test captures the root logger, exception text included |
| 7. Convert format refuses uneven rows, stores no extra fields | My probe ran the base commit's parser beside the new scan on 400,000 random texts (56,532 accepted, 343,468 refused): identical output or message every time |

**Costly shapes inside every limit** (shape, classify, flatten, infer, on one thread)

| Shape | Time | Allocated |
| --- | --- | --- |
| 750 columns x 1,000 empty rows | 731 ms | 1,291 MB (retained size in the committed corners spec: 47 to 86 MB) |
| 30 columns x 25,000 empty rows | 484 ms | 1,022 MB |
| 1,000 dotted names x 750 empty rows | 833 ms | 1,342 MB |
| 1,000 names sharing one hash code | refused in 16 ms | under 1 MB |
| Cells such as `1E+1500000000` and `1E-1500000000` | at most 11 ms | about 1 MB |

**Ordinary inputs unchanged.** 5,000 random in-limit sheets give the same JSON, column order included, as the old shaping. A source without `rowShape`
takes the same branch as before. The `JsonFlattener` edit changes a map whose entries are sorted by a unique path straight afterwards, so its output cannot differ.
The BigQuery check is in `read`, the one path of fetch and inference; ordinary 10,000-column results still load.

**Log lines.** I listed the log calls in `domain/connectors`, `domain/engine`, `domain/steps`, `services/sources`, `services/googlesheets` and `services/pipelines`,
and the JSON parse sites under `com/helio`. I found no other call on a source read that logs a JSON parser exception over a reply. The object-storage parsers
return fixed text and log nothing.

**Mutations (mine, all reverted; `git status` clean).** Five files changed at once: both exceptions logged again, the number-length guard removed, the
cell budget removed, inference and preview ignoring the row cap, the BigQuery check removed. 9 tests failed, at least one for each of the six.

**Gates (clean code, run by me).** `domain.connectors` and `domain.engine`: 3,369 passed, 0 failed, 10 canceled. `domain.steps`, `services.sources` and
`api.routes.sources`: 1,676 passed, 0 failed, 3 canceled. `check:schemas` and `check:openspec` report clean. Raw output: `.concertino/scratch/HEL-2203/sk-probe.txt`,
`sk-mut.txt`, `sk-g1.txt`, `sk-g2.txt`. I did not run the rest of the backend suite.

### Verdict: CONFIRM

### Non-blocking notes

1. **Preview's row cap has no direct test.** `RestRowShapeRowLimitSpec`, "build the rows of its row cap...", still passes when inference builds every row; only the
   out-of-range `rowCap` test caught that mutation, and only for inference. A preview of a sheet with 10 columns and 100,000 rows would pin both: without the cap it is refused at 1,000,000 cells.
2. **A 25,000-row sheet with 31 or more columns is refused at `rowCap` 25,000**, where main loads it. design.md accepts this, the feature is unreleased, and
   the message says what to do. The driver should know it, because it is the one realistic sheet that loses.
3. **`log.error("REST source request failed", e)` still logs the transport exception.** The log audit keeps it because no body is parsed there. An HTTP-level
   parse error may quote a piece of a malformed response head. I did not reproduce that; it predates this change and is outside AC 6.
