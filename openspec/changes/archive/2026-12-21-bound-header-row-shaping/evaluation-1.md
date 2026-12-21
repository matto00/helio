## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `c7264f4691549a55a9cbbf8960a49f1f815824b4` (merge of origin/main `c47525357`), diff against that base.

The production behaviour this change set out to deliver is correct in every check below. It fails on one task ticked without its
test, one contradicting README section, and one same-size instance of the same pattern that arrived with the merge.

### Phase 1: Spec Review — FAIL

- All seven acceptance criteria hold in behaviour, including "never a 500" (proven over HTTP, see Evidence).
- Task 3.2 is ticked but not fully done. It says "Route tests: ... refresh, infer and preview give 422". The committed tests in
  `GoogleSheetsSourceFlowSpec` call the services, not the routes, and no committed test infers a `header_row` source over a bound at all.
  See change request 1.
- Task 3.6 is ticked, but the connectors README now describes the row seam in two contradictory ways. See change request 2.
- No scope creep. No non-retired `CONSTRAINTS` entries. Specs, schema and API skill match the code (one omission, see suggestions).

### Phase 2: Code Review — FAIL

- The ticket asks for the same pattern to be looked for in connector code and fixed if it is the same small change. The merged BigQuery
  row builder has the quadratic column cost that design D3a removed here. See change request 3.
- Everything else passes:
  - Bounds are checked before any row is built, in the D3 order. The number length uses `Long` arithmetic and never expands.
  - Plain REST reads are unchanged: `bounded` ignores `maxRows` without a row shape, and `JsonFlattener.leaves` still lets the last pair
    win and sorts by path.
  - `isValidInt` / `isValidLong` accept and refuse the same values as before for the ranges allowed.
  - Imports, types and error handling are fine. Files are within the limit (`RestApiConnectorDriver.scala` 399 lines).
  - Skipped hooks are disclosed in both commit messages (CON-313).
- BigQuery, other points checked: `BigQueryTypes.scala:91` `toBigInteger` is bounded (at most 13 integer digits and precision 60 before the
  shift, tiny values return 0 first). Rows are padded to the result schema's width, not to a header in the data. Its own log lines hold
  the exception class and status only, and its replies go through the fixed `RestRequestIssuer` line.

### Phase 3: UI Review — N/A

Backend only. `schemas/**` and the change's specs are touched, but only a description string and spec text; there is no frontend change and no
wire-shape change, and the caller scoped UI out.

### Evidence (my own runs, output in `.concertino/scratch/HEL-2203/eval1/` of the main checkout)

- Merged tree compiles. The full backend suite ran in shards with 0 failures: domain and misc 4,811 tests, services and infrastructure helpers
  3,864, persistence 1,162, api 1,394 + 699 + 271 + 518 + 655 + 367, leftovers 71 (shards overlap, so these do not sum to a suite total).
  I compared spec names against the runs, and the nine left over were then run.
  One shard ran 637 s because my glob matched more than intended; it finished and passed.
- Hook checks: repo-integrity, format, schemas, spec-structure, openspec, scala-quality, no-credential-leak, test-temp-dir-hygiene,
  migration-versions, typecheck: all exit 0. Jest and eslint not run (no TypeScript changed).
- HTTP matrix through the real `ApiRoutes` on a bound server, temporary spec, since removed (`http.txt`):
  - Huge positive exponent, huge negative exponent, long name, 1,001 columns, 800 x 1,000 cells and header text: create 201 with
    `fetchError`; refresh, preview, infer, sample, dry run and run 422; connection test 200.
  - Same-hash names: create, dry run and run confirmed. Refresh, preview, infer, test and sample hit the 429 rate limit in my run and were
    not repeated; they share the mapping proven above.
  - `rowCap: 1E+1500000000`: 400. A non-JSON reply: only the class and `19 body bytes` in the log.
- Convert format: 1,500,000 random inputs (quotes, CR, LF, CRLF, blank lines, trailing commas, budgets) through origin/main's code and the
  new code gave identical output or identical error text, covering every error kind (`diff.txt`).
- Red run: re-run at the red commit `c493c4b9d` in a throwaway worktree: 27 passed, 12 failed, the same 12 tests as `red-run.txt`.
- Corners re-measured: slowest 1,265 ms, largest retained 86 MB. Both pass the stated condition.

### Overall: FAIL

### Change Requests

1. **Add the missing tests of task 3.2.** In `backend/src/test/scala/com/helio/services/sources/GoogleSheetsSourceFlowSpec.scala` (or a new
   spec if that suits its size, 321 lines now): (a) infer a `header_row` source over a bound and expect the limit refusal;
   (b) assert the HTTP status through `ApiRoutes`, which the spec already builds: 422 for `POST /api/sources/:id/refresh`,
   `POST /api/sources/infer`, `GET /api/sources/:id/preview` and `POST /api/pipelines/:id/run`, and 201 with `fetchError` for
   `POST /api/sources`. One over-limit sheet is enough. Behaviour is already right, so label it a guard; no production change.
2. **Fix the stale seam text in `backend/src/main/scala/com/helio/domain/connectors/README.md:90-93`** ("Format and flattening"). It says
   `RestRootSelector.rows(json, rootSelector)` is the row-shape seam, that runs, inference and preview all reach it, and that "`rows` takes no
   config today; a row-shape option has to widen its signature". After this change runs use `bounded` and inference and preview use `read`;
   only the paged path and the ephemeral infer use `rows`. As written it sends a connector author to the form with no row limit, and it
   contradicts lines 173-176 of the same file.
3. **Make the BigQuery row builder linear in columns.** `BigQueryTypes.row` (`backend/src/main/scala/com/helio/domain/connectors/BigQueryTypes.scala`,
   last lines) builds each row with `ListMap(...: _*)`. Measured: 1,000 columns x 750 rows 842 ms, 10,000 columns x 75 rows 8,727 ms on
   one thread, and the query's author picks the column count. Use `VectorMap.from(...)` as `RestRowShape.shaped` does (same column order, same last-wins
   result), and update the comment and import. Keep a column-order test and add a wide-row guard with a generous limit.

### Non-blocking Suggestions

- `schemas/sources/data-source.schema.json:238` lists four of the five bounds; add "at most 8 names sharing a hash code".
- `log-audit.md` predates the merge; add the two BigQuery log lines (`BigQueryConnectorDriver.scala:132`, `:160`), both KEEP.
- `HeaderSameHashMessage` ("look alike to the reader") may puzzle a user whose names look different. The advice to rename is right.
