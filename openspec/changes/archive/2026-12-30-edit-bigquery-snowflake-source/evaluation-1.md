## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit: 50627b745ca923a0c943a0523be3087834821267 (base 8df6157373df95fc73d27b2be2c6d0ee8d440e57).

### Phase 1: Spec Review — PASS

- Editable and fixed keys match ruling 1. `WarehouseSourceConfigEdit` refuses every fixed key by name, with any value and beside an
  editable key, for both BigQuery shapes and Snowflake. The key link, client email and fingerprint are copied from the stored source.
- No edit causes a billed read. BigQuery sends one dry run or one `tables.get`; a row cap edit sends nothing; Snowflake gets nothing at
  all, and the app refreshes once after the user confirms (rulings 2, 3).
- Open owner points, judged only as ruled: a full token can edit a query, tested per shape in one route test, and there is no re-read
  button. No text names a control that the app lacks.
- The read-only checks hold for session and token, by create's own validator. Create keeps its order of checks.
- The schema, the API contract, `docs/snowflake-sources.md`, the README and helio-mcp agree with the code. No migration, flag or scope change.
- Constraints C1 to C7 hold in the diff. No file passes 400 lines because of this change.
Issues: none that block. See suggestion 1 for a wrong evidence reference.

### Phase 2: Code Review — PASS

Checks reused after `gate-run.sh check` or, for those recorded on 46c74188e, after checking with git that only a README, one Scala spec
and `tasks.md` changed since:
- lint, typecheck, build, schemas, helio-mcp types, tokens: exit 0. `npm test`: 1,451 and 14,381 tests passed (helio-mcp's file included).
  Format is recorded on 54b1fccf9.
- backend `services.sources` 1,070 passed, `domain.connectors` 2,248 passed, source routes/billed/limits 843 passed (REUSE, 40e54cc18).
- The full backend suite was not run, as instructed; it is still owed on the final code after the merge from main.

Run by me on this commit:
- `eval-spot-backend`: the four config-edit specs, 25 passed. `eval-spot-frontend`: 9 suites, 132 passed.
- `scala-quality`, `openspec`, `test-rules`: exit 0.

Deliberate faults of my own, applied with `git apply` and reverted:
- `credentialId` not copied on a BigQuery edit, and a description only when the value changed: 11 of 19 service tests failed, among them
  "keeping the project and the key" and "describe the source again when the named query is the stored one".
- The form rebased after a failed read of a billed source: both repeat tests failed (2 of 25).

The executor's red and fault files are byte-identical to the scratch copies and fail for the stated reasons.
Issues: none that block.

### Phase 3: UI Review — PASS

Own script against port 7753 and the lane database, 1280 and 390 px, light and dark, for a BigQuery query, a BigQuery table and a
Snowflake source next to the SQL form (Snowflake also at 1100 and 768):
- No horizontal overflow, nothing off screen. Blocks, controls and buttons follow the SQL form's layout.
- "Back to editing" sent 0 requests and kept the typed text, each time.
- Failed read from the real backend (stored key missing): the edit stays saved, the notice shows, the old columns stay. Saving and
  confirming again really repeats it: a second PATCH, and for Snowflake a second PATCH and refresh.
- Success path (answers stubbed in the browser): the form closes; Snowflake sends one PATCH and one refresh, with "Saving…" shown and
  disabled meanwhile.
- Row cap 99999, a `DELETE` and the table `other.t` are refused with a clear message.
- Console: only the browser's own lines for the 400 and 422 answers I provoked. No exception.
- The confirm button works from the keyboard; every control has a name.
- Not provable here: what live BigQuery puts in a dry run's reply, and any live Snowflake answer.
Issues: none.

### Overall: PASS

### Non-blocking Suggestions
1. `removed-tests.json:39` cites `evidence/mutation-limit-text.txt`, which exists neither in the change folder nor in scratch. The fault was
   shown: `evidence/mutation-read-only.txt` line 646 has "still classify ..." failing at `SourceReadLimitClassificationSpec.scala:62`. Correct
   the file name before the change is archived.
2. `SourceConfigEditService.scala:4` lost the space in `GcsConnectorDriver,RestApiConnectorDriver`, and `SourceBigQueryOps.scala:38`
   has `raw  <-` out of line with its neighbours.
3. `BigQueryConnectorDriver.NoColumnsMessage` advises a refresh over the API without saying that it runs the query and is billed. The
   contract says so; the message could too.
