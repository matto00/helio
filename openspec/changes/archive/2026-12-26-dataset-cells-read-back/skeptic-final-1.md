## Skeptic Report — final gate (round 0, skeptic-final-1.md)

Reviewed `86e6619d28b926657a82701474708319b246276f` against `92dcc42bf55baaf23b767e3e7d27f3cdebdd0295` (origin/main,
resolved live).

### What I verified (with evidence)

**Diff.** I read the whole `backend/src/main` diff, the new specs, `stores.md` and `design.md`.

**AC 1: a write the store can't read back is refused with a clear message, by HEL-604's rule.** Met.
- One rule: `domain/model/StorableJson.scala`. `WebhookPayloadReader.storable` and `WebhookSourceConfigPayload` call it. A search
  of the main sources finds no second character list; the webhook's own raw-U+FFFF pre-check was there before.
- Writers re-derived from the code: every caller of `createStatic`, `submitForm` and the row write requests ends in
  `DatasetRowValidator`, and `newDatasetSourceAction` has its own storability check.
- My own probe through the running app (ports 7702/10609, database `helio_hel2270`), on cases the evaluator's list lacks:
  - A `file` control submitted as JSON with `sizeBytes` of `1e500`, `1e2000000000`, `1e-2000000000`, `-1e2000000000`, and with a
    raw U+FFFF in `contentType`: `400` field error on `photo` in 80 to 145 ms, 0 rows stored. (`validateFilePlaceholder` calls
    `toLong` before the check; harmless on this JVM.)
  - A counter's `delta`, and its injected `value`, with three extreme numbers: `400` on the right field, 0 rows.
  - A pipeline whose first run writes a new dataset from a stored U+FFFF row: the run is `422`, history says `row 1: field 'note'
    — contains a character ...`, no dataset is created. After deleting the row the next run creates it and rewrites the step target.
  - U+FFFF after the end of the JSON, before it, or between tokens: `400 The request body is not valid JSON.`. After an escaped
    backslash: the row and field refusal.
- Edge values that must pass do: the largest double, `-0.0`, `1e-390`, U+FFFE and an emoji all read back through rows and preview.

**AC 2: REST, SQL and saved run rows checked, result written down.** Met: `stores.md`. Its live claims I repeated hold: with
U+FFFF put by SQL into a cell and into a column name, the source list, schema, rows, preview, append and a run all work; a
schema change over the bad cell is `409`; after the cell is edited the column can be renamed.

**Repair question.** Answered in `stores.md`: a U+FFFF row can be repaired in the app; a stored `1e500` cannot, and the smallest
way out is proposed, not built.

**Tests, my run.** `testOnly` over 50 suites (all new specs, webhook, row validator, schema migration, form submit, data source
routes, assistant and authoring conversations): 593 passed, 0 failed.

**Root cause and regression proof.** The red run is committed before the fix (`bda93bd8d`), and eleven mutation outputs show
each check failing a spec when removed.

**Scope.** No migration. No `frontend/` file changed, so there is no design review. The largest touched main file is 391 lines.

Cleanup: servers stopped with `stop-servers.sh`, sbt ended by its own `shutdown`, my one user and its rows deleted by exact id.

### Verdict: CONFIRM

### Non-blocking notes
- `StoredJson`'s comment says every parse of stored JSON goes through it. Stored step and source configs are still parsed by
  their own codecs (a stated non-goal), so the sentence is wider than the code.
- When a column name stored before this change holds U+FFFF, a type error on it still quotes the name. That is a name, not a
  value, so it is within the spec.
- I agree with the evaluator's two test suggestions (assert the message for `1e99999999999`; assert that the multipart text is not
  logged).
- The open items in `stores.md` (a raw U+FFFF in fetched data fails the fetch; a stored `1e500` cannot be listed, and the grid
  shows it as "no rows yet") should go through follow-up triage.
