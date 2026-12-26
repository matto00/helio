## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at 92dcc42bf55baaf23b767e3e7d27f3cdebdd0295 (no code on the branch). `prior-reports.sh`: `READY count=1`.
Paths are under `backend/src/main/scala/com/helio/` unless they say otherwise.

### What I verified (with evidence)

- **The six round 1 requests are met** (below). The MODIFIED requirement was diffed against the base spec: only the two
  intended sentences changed, and no scenario was lost.
- **D2, D4, D6 against the code.** Cells, defaults and form options all reach `validateValue`. `newDatasetSourceAction` is
  the only dataset writer without the validator. A `Left` from `rewriteUpsertTargetAction` has the same type its other
  failures have, so D4 fits. `planField` counts retype failures through `validateValue`, so D6's "before the retype
  count" order is needed and is stated.
- **D5's reader list against `git grep parseJson / JsonParser(`.** Complete for dataset rows, dataset schemas, Outputs, the
  patch-set journal and the panel configs. The drift baseline (`last_source_schema`) is compared in SQL, not parsed.
- **How U+FFFF really arrives (new).** The plan assumes the character reaches the validator. It does only when the client
  sends the six-character escape.
  - `node`: `JSON.stringify` of a string holding U+FFFF gives the raw bytes `ef bf bf`, no escape. So the browser sends it raw.
  - jshell against spray-json 1.3.6, on UTF-8 bytes: control body `{"v":"SECRETb"}` parses; the same body with a raw
    U+FFFF before `b` fails with `ParsingException: Unexpected end-of-input ... {"v":"SECRET`; with the escape it parses.
  - `api/http/BodyDecodeErrors.scala` turns that exception into `The request body is not valid JSON.`

### Stated selection criterion

"what a dataset accepts can be read back; one rule; clear refusals; already stored U+FFFF is readable." (design.md, Goals)

### Prior change requests

- skeptic-design-1.md #1: "The number rule accepts numbers that a pipeline run cannot read back, and the spec says it can."
  - "(a) decide on purpose about numbers with no finite `Double` ... say in the design what happens to `1e-399`" — RESOLVED
    (D1: a non-finite double is refused; `1e-390` is accepted and a run reads 0)
  - "(b) restate the read-back promise so it is true" — RESOLVED (spec: "equal through the row list and the preview; a
    pipeline run SHALL read a number as its nearest double")
  - "(c) fix the `1e399` scenario, the refusal text and the boundary values in 3.1 to match" — RESOLVED (spec scenario now
    `1e500` or `1e309` refused; D2 text; task 3.1)
- skeptic-design-1.md #2: "D4 leaves its main choice open, and the code already answers it."
  - "State that this path checks storability only, before inference, with the same `row N: field 'x' — ...` text from one
    shared renderer." — RESOLVED (D4)
  - "Task 2.5 and a test must pin that a first run with a mixed column and with an object cell still creates the dataset."
    — RESOLVED (tasks 2.5, 3.3b)
- skeptic-design-1.md #3: "D5's reader list misses two stored copies of values that D2 now accepts."
  - "`patch_set_applications.edits`" — RESOLVED (D5, task 2.2)
  - "`panels.form_config`" — RESOLVED (D5, task 2.2; `output_controls` added too)
  - "the `JsonParser(schemaText)` calls in `PatchSetApplyService` (260, 341) and `PatchSetUndoDatasetLaterWork` (48)" —
    RESOLVED (D5)
  - "Add a test for undo of a dataset create whose default is `1e150`, and for a form with a `1e150` initial value." —
    RESOLVED (task 3.3b, two spec scenarios)
- skeptic-design-1.md #4: "Numbers inside an object cell are not clearly covered." — RESOLVED (D1 "at EVERY depth", spec
  scenario "An extreme number inside an object cell", task 3.1)
- skeptic-design-1.md #5: "A stored bad default is written into new rows without a check." — RESOLVED (D2's default-fill
  paragraph, spec scenario "A default stored before the check", tasks 2.3 and 3.3)
- skeptic-design-1.md #6: "The spec delta contradicts the requirement it leaves in place." — RESOLVED (MODIFIED entry
  present and diffed; task 2.3 updates the comment)

### Criterion drift

Unchanged: the Goals sentence is the same one round 1 recorded. The finite-double test is a refinement of "can be read back".

### Verdict: REFUTE

### Change Requests

1. **A U+FFFF typed or pasted in the app never reaches the new rule, so the promised refusal is not what a user sees.**
   The browser sends the character raw, and the parser fails on the request body before any dataset code runs. Results
   from the code and the probe above:
   - Create, refresh, append, replace, row edit, schema change and the JSON form submit answer `400` "The request body is
     not valid JSON." No row, no column, no hint. That fails the ticket's "clear message", the brief's "names the row and
     the column", and three spec scenarios as written ("U+FFFF in an appended row", "A form submission", "A name holding
     U+FFFF"). Task 3.6 (the grid and a form show the refusal text) cannot pass.
   - A form submit with a file is worse. `api/routes/panels/PanelRoutes.scala:186` calls `parseJson` on the `values` part
     inside the route. The exception goes to `TopLevelErrorHandlers.topLevelExceptionHandler`: `500 Internal server
     error`, and `log.error(..., ex)` writes spray's message, which quotes the submitted text. That breaks C3 today.
   HEL-604 handled exactly this case: `WebhookPayloadReader.parse` looks for the raw character before the parser.
   Required: a design decision for request bodies. Recommended: the same escape as `StoredJson`, applied before the
   parse on the body of every dataset-writing and form-submitting route, in one shared unmarshaller, so D2 and D3 answer
   as specified; and the multipart `values` part parsed through it, with a parse failure as a `400` that logs no body.
   State which routes get it (patch-set apply and other JSON creates of a dataset included, or why not). Tasks 1.2 and
   3.2 must send BOTH forms, raw and escaped. A red spec that sends only the escape would pass and hide this. If you
   choose not to do it, the spec scenarios, task 3.6 and `stores.md` must say what a raw character gets, and the 500
   with the logged value must still be fixed.

2. **The same gap makes the `node-snapshot-persistence` promise false.** It says "A run over data holding the character
   SHALL NOT fail because of it", with a REST source as its scenario. A REST API that sends the character raw (as any
   `JSON.stringify` server does) fails at the fetch: `domain/connectors/RestRequestIssuer.scala:214` parses the body with
   spray and answers "Failed to parse JSON response". The JSON file, NDJSON and Parquet readers
   (`services/sources/formats/JsonDocumentRows.scala:30`, `NdjsonRows.scala:37`, `ParquetRows.scala:59`) have the same
   parse, so one such value fails the whole S3 or GCS object. SQL and CSV do not go through it. The cause is the same and
   the fix is as small as D5's. Required: either escape at these four parses (check it against the parse-size estimate in
   `RestRequestIssuer.decode`), or limit the requirement to rows that were fetched and report the rest as a follow-up. In
   both cases D8 must list the raw and the escaped result separately for REST, S3 and GCS, and task 1.3 and 3.5 must
   probe both.

### Non-blocking notes

- `AuthoringConversationRepository` (`latest_patch_set`, `latest_proposal`, both `jsonb`) also reads with spray's default
  100-character limit. A proposed form with an initial value of `1e150` would make that conversation unreadable. It is
  the same class as D5's list. Add it, or name it in `stores.md`.
- `mapWriteBackRows` quotes undeclared column names in its refusal. A name is not a value, so C3 holds, but a name with
  U+FFFF would be printed there, against D3's "the name is not quoted".
- Task 1.4's `1e99999999999` in the multipart form is a `NumberFormatException` at the same line 186, so record that path too.
