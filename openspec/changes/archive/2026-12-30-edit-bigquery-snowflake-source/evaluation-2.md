## Evaluation Report — EVAL_CYCLES=0 (evaluation-2.md)

Reviewed commit: f5015b70089b7b1908ae12e5de4d0831d505a412. Scope: f95b9b729, the merge fb090c55e, the "Re-read columns" button
(640ecb19f to f5015b700), and whether anything passed in evaluation-1 broke.

### Phase 1: Spec Review — FAIL

Verified:
- The first press sends nothing. One confirmation sends one refresh, also after a double-click and after a forced click in a reopened form.
- The cost texts are true. Snowflake's refresh runs the `LIMIT 0` statement. A BigQuery query refresh runs the query with
  `maximumBytesBilled` 1 GiB. A BigQuery table refresh sends `tables.get` and `tabledata.list`, no query.
- One running state per source covers the button, a confirmed save until its read ends, and "Refresh source", also in a reopened form.
- Untouched controls follow the fetched list. Text typed before or during a re-read stays, also when the list fetch fails.
- The merge is an automatic one: `git show --remerge-diff` is empty. The connectors README and the API contract skill hold exactly both
  sides' changes. After it, helio-mcp, the contract, `docs/snowflake-sources.md` and `messages.md` name the button.
- The three points of evaluation-1 are fixed.

Issue: the changed assertion in `EditSourceSettings.rowCapNotice.test.tsx` hides a regression for SQL, REST, GCS and S3 forms (change request 1).

### Phase 2: Code Review — FAIL (same issue)

- `run-gate.sh`: lint, format, test and build REUSED (c1127db96; only `openspec/changes/` differs since). `gate-run.sh check`: REUSE for
  typecheck, schemas, helio-mcp types, openspec, scala-quality, test-rules, tokens and the three backend groups.
- Run by me on this commit: `eval2-spot-frontend`, 19 suites and 253 tests passed; `eval2-spot-backend`, 16 passed. No full backend suite, as instructed.
- My deliberate fault (a kept outcome never goes stale): 1 of 19 re-read tests failed, the right one. The executor's five faults fail for
  the stated reasons, and the files are copies of the scratch output.
- My probe through the real `SourceDetailPanel` with a SQL source: change the query to `SELECT new`, save, confirm, press "Edit settings"
  twice while the request is out, then let it succeed.
  - With main's `EditSourceSettings.tsx`: the reopened form closes.
  - On this branch: it stays open, shows `SELECT old`, and says nothing about the save.

### Phase 3: UI Review — PASS

Port 7753, lane database, own script: a BigQuery query, a BigQuery table, a Snowflake source and a Snowflake source without columns, next to
a SQL form; 1280 and 390 px, light and dark. The SQL source, the missing columns, the slow answer and the success were made in the browser; the failures
are the real backend's (stored key missing).
- No overflow in any state. At 390 px the third button wraps under the other two. The style matches the SQL form's buttons.
- The button works from the keyboard, and focus returns to it after "Back to editing" and stays there while reading.
- Running: "Re-reading…", Save disabled, the same after closing and reopening, "Refresh source" disabled. One POST in all.
- Success: "The columns were read.", a query saved elsewhere appears, a typed row cap of 77 stays.
- The SQL form does not offer the button. The console shows only the browser's lines for the 422 and 502 answers.

### Overall: FAIL

### Change Requests

1. `frontend/src/features/sources/ui/EditSourceSettings.tsx`, `saved()`: `if (mounted.current) onClose();` also applies to SQL, REST, GCS
   and S3. Their forms do not follow the stored values (`useEditSourceSettings` does that for the two warehouse kinds only), so a form closed and opened
   again during a save now stays open with the settings from before the save. The user sees the old query, and a save from there can put it
   back; a Sheets form sends its whole `parameters` map, so changing the range would also restore the old tab. On main that form closed.
   Design D6a says that other kinds stay as they are.
   Fix, one of:
   - keep `onClose` unguarded for the other kinds (`if (mounted.current || !warehouse) onClose();`), which is main's behaviour; or
   - let `SourceDetailPanel` ignore an `onClose` that comes from another source's form, which also mends main's older fault of closing
     that form, and keep the guard in the form for the warehouse kinds only.
   Restore the original assertion (`expect(onClose).toHaveBeenCalled()`) in `EditSourceSettings.rowCapNotice.test.tsx`, and add one case
   to an existing test file: a SQL form reopened during its save does not stay open with the old query. Correct D6a's sentence to match.

### Non-blocking Suggestions

1. "The old columns stay" on a source without columns is a fault, a small one: the block below it says that the schema is missing. For such a source
   say only "The source could not be read: <reason>". Worth doing in the same round (`ColumnReadNotice.tsx`, `messages.md`, one test).
2. When a confirmed save ends with a 5xx or no answer after its form was closed and reopened, the reopened form says nothing
   (`saveAndReadColumns` keeps only a 4xx). The requirement says that the reopened form tells how the read ended, and the server's `503`
   text here is "Your edit was saved, but ...". Keep the message for that case, without claiming that nothing was saved.
