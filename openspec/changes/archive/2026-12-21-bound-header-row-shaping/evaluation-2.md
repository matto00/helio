## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `eedf1f9a48c8ecd3cc9ded3dcbdc2b8657cfb338` against origin/main `c4752535723f43631d372a0e052f1965a4f422f5`.

### Phase 1: Spec Review — PASS

Issues: none. All three change requests of evaluation 1 are met, and the schema and log-audit suggestions were taken.

1. **Route guards.** `HeaderRowLimitRoutesSpec` goes through the real `ApiRoutes`: create 201 with `fetchError`; refresh, preview, infer and
   run 422 with the curated message; the run names the source and no column.
2. **README seam.** Lines 90-95 now name `bounded`, `read` and `rows` with the right callers. Checked against the code; it agrees with the
   Google Sheets notes in the same file.
3. **BigQuery rows.** `BigQueryTypes.row` builds a `VectorMap`. Values, padding and column order are unchanged.

### Phase 2: Code Review — PASS

Issues: none blocking.

- **Mutations.** The saved runs match `mutations.md`: R1 fails 4 tests (502 instead of 422, and the generic run message), R2 fails 5 (200 instead
  of 422, no `fetchError`), R3 fails 1. Every guard is failable. I read these runs; I did not repeat them.
- **`red-run-2.txt`** is byte-identical to the runner output in the lane scratch: 1 failed (2,142 ms against 750 ms), 2 passed. It fits my cycle 1
  measurement of the same code (10,000 columns x 75 rows, 8.7 s).
- **The 750 ms limit is safe.** The same work from a cold JVM took 25 ms here, then 9 to 11 ms on repeats. That is 30 times under the limit, so
  a runner several times slower still passes, while the old code is about 3 times over it. 10,000 columns x 75 rows now takes 71 ms.
- **Tests.** connectors, api/routes/sources, services/sources and the BigQuery specs: 2,227 passed, 1 failed. The failure is
  `SqlRowReaderSpec` "abort from the reader thread, before the result is closed, when only the per-row check can reach the deadline"
  (`0 was not equal to 1`, line 154). It is not from this diff: no SQL reader or spec file is touched. The spec passed 3 of 3 when run alone
  afterwards, and in all of my cycle 1 runs. It looks like a timing race (300 ms deadlines across threads); I did not probe the cause. It is not on the
  known-flake list, so it should be named if CI hits it.
- **Hook checks** exit 0: schemas, format, openspec, spec-structure, scala-quality, no-credential-leak, test-temp-dir-hygiene. The skipped hook
  is disclosed in the commit message (CON-313).

### Phase 3: UI Review — N/A

No frontend change; the schema change is description text.

### Overall: PASS

### Non-blocking Suggestions

- **Remaining cost in BigQuery rows, for triage.** Column names that share one hash code are still quadratic in a `VectorMap`: 1,000 such columns x
  75 rows took 285 ms, 10,000 x 5 rows took 2,770 ms. The query's author picks the names, though they need their own Google Cloud project, and I
  did not check that BigQuery accepts such a query. Header-row shaping has the 8-name limit for this; BigQuery has none.
- The connection-test guard in `HeaderRowLimitRoutesSpec` uses a plain URL, not the `header_row` source its heading implies.
  `GoogleSheetsSourceFlowSpec` covers the `header_row` case at driver level, and my cycle 1 HTTP run got 200 for it.
- `files-modified.md` does not list the cycle 2 files (`BigQueryTypes.scala`, `HeaderRowLimitRoutesSpec`, `BigQueryRowWidthSpec`).
- The cycle 2 red run was committed together with the fix, not before it. The verbatim output is there, so the evidence stands.
