## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at 92dcc42bf55baaf23b767e3e7d27f3cdebdd0295 (no code on the branch). `prior-reports.sh`: `READY count=0`.
Paths below are under `backend/src/main/scala/com/helio/` unless they say otherwise.

### What I verified (with evidence)

- **Cause, U+FFFF: right.** spray-json 1.3.6 `JsonParser.scala:59` `EOI = '￿'`. A jshell probe against the jar:
  a raw U+FFFF inside a string gives `Unexpected end-of-input`.
- **Cause, numbers: right.** Postgres 18.7: `'[1e399]'::jsonb::text` is 402 characters (400 without the brackets), and
  the parser's test is `numberLength <= maxNumberCharacters`. So "at most 400 characters written out" matches the reader
  exactly. The longest `Double` I tried is 327 characters, so "400 covers every Double" holds.
- **D5's escape: right.** For a stored `a\` + U+FFFF, jsonb text holds `\\` and then the raw character. The replacement
  gives `\\` + the escape, which parses to the original. The character can only be inside a string.
- **Writers.** All of them pass the validator, except `newDatasetSourceAction`: `insertDatasetSource` (create, after
  `validateStatic`), `replaceRowsAction` (refresh, replace), `appendRowsAction`, `appendBuiltRowAction` (form submits),
  `patchRow`, `persistMigrationAction`, `writeExistingDatasetAction`. MCP and patch-set creates use the same services.
  The plan's list is complete at the function level. CR 4 and CR 5 are two holes inside the validator.
- **D3's call sites: right.** Defaults are validated in `validateStatic`, `DataSourceRefreshOps` and `resolveEditSpecs`.
- **D6: sound.** An unstorable kept cell would hit `persistMigrationAction`'s safety net and answer 500.
- **The two streamed schema readers** (`DataSourceStoredSchemaOps`, `DataSourceListPageOps`) do not parse with spray, so
  they do not need D5.

### Stated selection criterion

"what a dataset accepts can be read back; one rule; clear refusals; already stored U+FFFF is readable." (design.md, Goals)

### Verdict: REFUTE

### Change Requests

1. **The number rule accepts numbers that a pipeline run cannot read back, and the spec says it can.**
   `specs/dataset-schema-validation` says "Every value a write accepts SHALL read back equal through the row list, the
   preview and a pipeline run's read", and a scenario requires `1e399` to be accepted. A run reads a dataset with
   `parseStaticRows` -> `jsValueToAny` -> `n.toDouble` (`domain/engine/PipelineRowJson.scala:62`). Probe: `1e399` becomes
   `Infinity`, and `JsNumber(Infinity)` is `JsNull`, so the run's Output silently holds null. `1e-399` becomes `0.0`.
   A long integer (over 2^53) loses digits, which is documented HEL-893 behaviour. So the sentence cannot be met, and
   task 3.1/3.2 cannot prove it.
   Required: (a) decide on purpose about numbers with no finite `Double` (recommended: refuse them, since the title is
   "extreme number" and the browser's `JSON.parse` also gives `Infinity`, so a later row save would send null; the 400
   character limit still covers the small side); say in the design what happens to `1e-399`; (b) restate the read-back
   promise so it is true: equal through the row list and the preview, and for a run the nearest `Double`; (c) fix the
   `1e399` scenario, the refusal text and the boundary values in 3.1 to match. If `1e399` stays accepted, the design must
   say that a run shows null for it, and why that is acceptable.

2. **D4 leaves its main choice open, and the code already answers it.** "if the validator would refuse a mixed-type column
   that is stored today, check storability alone instead": it would. `inferShallowFromJsObjects` widens number + string to
   `string` (`SchemaInferenceEngine.scala:239`, and `inferJsonType` gives `string` for objects), while `validateValue`
   refuses a `JsNumber`, `JsBoolean` or `JsObject` under `StringType`. So `DatasetRowValidator.validate` would fail runs
   that succeed today: mixed columns, and any `binary-ref` map column from an image or PDF source. Required: drop the
   first option. State that this path checks storability only, before inference, with the same `row N: field 'x' — ...`
   text from one shared renderer. Task 2.5 and a test must pin that a first run with a mixed column and with an object
   cell still creates the dataset.

3. **D5's reader list misses two stored copies of values that D2 now accepts.** Both columns are `jsonb` and are read with
   spray's default limit of 100, so an accepted `1e150` is 151 characters there and does not parse (probe: "Number too
   long").
   - `patch_set_applications.edits`: `PatchSetApplicationRepository.scala:173`. `captureCreatedDataset` and
     `withInlineStamps` copy the declared schema, defaults included, into the journal. Today the copy step itself fails
     and is caught with a warning, so undo falls back. Once D5 makes `dataset_schema` readable, the copy succeeds, the
     journal row becomes unreadable, and `PatchSetUndoService.undo` (line 77) fails at `findById`. The plan would
     introduce this. The spec scenario "A long number as a default" does not catch it.
   - `panels.form_config`: `PanelRowMapper.scala:160`. D2 claims "form config options and initial values" as covered, but
     an accepted `1e150` option or initial value cannot be read. The `catch` there takes `DeserializationException`
     only, and spray's `ParsingException` is a `RuntimeException`, so the whole dashboard read fails.
   Required: add both readers, and the `JsonParser(schemaText)` calls in `PatchSetApplyService` (260, 341) and
   `PatchSetUndoDatasetLaterWork` (48), to D5 and task 2.2 by name. Add a test for undo of a dataset create whose default
   is `1e150`, and for a form with a `1e150` initial value.

4. **Numbers inside an object cell are not clearly covered.** `binary-ref` accepts any JSON object
   (`DatasetRowValidator.scala`, `case (BinaryRefType, _: JsObject)`). D1 moves `storable` "unchanged", and it returns
   true for every number. D2 says the object "is walked, names included", without numbers. The spec's number bullet speaks
   only of a cell that is a number. `{"sizeBytes": 1e500}` sent to the rows API would be stored and would break every read
   of the source. Required: say in D1/D2 and the spec that the number rule applies at every depth, and add a test.

5. **A stored bad default is written into new rows without a check.** `validateRowStructured` fills a missing cell with
   `case Some(d) => Right(d)` and never calls `validateValue`. Today a schema with U+FFFF in a default cannot be parsed,
   so nothing is written. After D5 it can, and an append, edit, replace or form submit that leaves the field out stores
   U+FFFF in a new row. That contradicts "Every write ... SHALL be refused when a cell holds ..." and then blocks the next
   schema change through D6. Required: check the filled value too, or state the exception, and add the case to 3.3
   (including that the user can repair the default by a schema change).

6. **The spec delta contradicts the requirement it leaves in place.** The base `dataset-schema-validation` requirement "A
   row write is validated against the dataset's declared schema before persisting" says `string` is "any JSON string",
   `float` is "any JSON number" and `binary-ref` is "any JSON object", and that one reason template is used for every
   rejection it describes. The delta only ADDs a requirement, so after archiving both stand. Required: a `MODIFIED`
   entry for that requirement that points to the new rule (and the comment on `validateValue` updated with it).

### Non-blocking notes

- Zero with a negative scale: `0e500` has precision 1 and scale -500, so a plain formula gives 501, but jsonb stores `0`
  (length 1). `0e-500` really is 502 characters. Treat zero as its own case, or 3.1 will disagree with Postgres.
- `inferJsonType` does `remainder` on numbers, so in D4 check before inferring. Run rows are mostly `Double`s today, so
  this is about order, not a known fault.
- The webhook store also accepts `1e399`, and a run of it goes through the same `toDouble`. Put it in `stores.md`.
- Panel, step and Output configs that name a column holding U+FFFF stay unreadable after D5. The node-snapshot spec
  scenario promises "a dashboard panel on it", so say which panel (one that binds no such name), or that scenario can
  fail for a reason the plan calls a non-goal.
- D5's first sentence limits it to callers of `ParserSettings` and three schema columns. A short list of readers in the
  design would let the final gate check it quickly.
