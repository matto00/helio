## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit `dc22b33b6a85361b7101401eaebd97eeb3c70dd8` against base `92dcc42bf`.

### Phase 1: Spec Review — PASS

Issues: none.

- AC 1 (preview = schema = run for one file): met for files of up to 100 rows, compared through the real service, the stored schema and
  an engine run, for both vendors. Past 100 rows the schema/run gap predates this change; the preview follows the schema (design D1,
  README, preview-columns.md note 1). Disclosed, not reinterpreted silently.
- AC 2 (prefix, pattern, newest): covered by three guards per vendor.
- AC 3 (one test comparing the three): `threeWays` in `ObjectPreviewColumnsSpec`.
- C2: `0ae83cee3` holds the spec, the fixture and `red-run.txt` and no file under `backend/src/main`; the fix is in the later `dc22b33b6`.
  `red-run.txt` is byte-identical to the scratch capture: 12 passed, 16 failed, for the stated reason (`Set("address", "id")`).
- C3: the only traversal is `JsonFlattener`; `ObjectRowUnion.flatten` is reused. C4: no frontend, migration, flag, schema or wire change.
- All tasks are done; `openspec validate --strict` passes.

### Phase 2: Code Review — PASS

Issues: none.

Gates run by me on the final commit:

- `testOnly` over the object-storage, flattening, source-service, webhook and BigQuery service specs: 44 suites, 496 passed, 0 failed.
- `check-scala-quality`: clean; no new soft-budget warning from the changed files.
- `testFull` was NOT rerun by me. I read the executor's log (1476 suites, 15789 passed, 0 failed, 26 canceled); it predates the final
  import-only edit. CI must supply the full run on this commit. No frontend file changed, so frontend gates do not apply.

Claims checked:

- `mutations.md`: the counts and test names for all four mutations match the saved runner logs (4, 2, 10, 16 failures). The recorded hash of
  `ObjectPreviewRows.scala` differs from the committed one, consistent with the later import edit; the other two files match.
- My own mutation on the committed code (the old 11-row window, and 11 rows shown): 8 of 28 failed, four per vendor: "show at most 10 rows",
  the map test, the late-column test and "names spread over rows past the tenth". So "at most 10 rows" is a live guard, which
  `mutations.md` lists as not mutated. The file was restored; its hash is `0f93cf3f...` as committed and the tree was clean.
- `preview-columns.md`: every named spec exists, and the REST and webhook probe logs show the quoted output (schema `a.b, a.late`,
  preview `a.b`). SQL and BigQuery rows are labelled as read from code; `SqlRowReader` does use `getString`.
- Limits: permit, size, value and rows-pool charges still run inside `readRows` before flattening, and the refusal reaches the user as a
  `422` naming the source.

### Phase 3: UI Review — N/A

Backend only; no trigger file (`frontend/**`, `ApiRoutes.scala`, `schemas/**`, `openspec/specs/**`) changed.

### Overall: PASS

### Non-blocking Suggestions

- Follow-up, MINOR (already reported by the executor): REST and webhook previews omit a schema column that starts after row 10. Different
  cause (both flatten), so correctly left out of this ticket.
- `mutations.md` could now say that "show at most 10 rows" has been shown to fail. The `truncated` and JSON-value guards remain unmutated.
