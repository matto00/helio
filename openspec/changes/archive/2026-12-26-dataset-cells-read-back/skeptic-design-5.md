## Skeptic Report — design gate (round 5, skeptic-design-5.md)

Reviewed at 92dcc42bf55baaf23b767e3e7d27f3cdebdd0295 (no code on the branch). `prior-reports.sh`: `READY count=4`.
Paths are under `backend/src/main/scala/com/helio/` unless they say otherwise. Everything here was read in the code or
the artifacts; no test or probe was run this round.

### What I verified (with evidence)

- **D5's new rule covers round 4's gap.** I listed every `parseJson` and `JsonParser(` in `backend/src/main` with `git grep`.
  - Under `infrastructure/persistence`, "every parse goes through it" covers all four mapped columns of
    `AuthoringConversationRepository` (139-152), the patch-set journal, form and Output configs, `outputs.schema`,
    `dataset_schema` and `inferred_schema`. A source guard keeps it so.
  - Outside it, `AssistantConversationService.deserialize` (197), `PatchSetApplyService` (260, 341) and
    `PatchSetUndoDatasetLaterWork` (48) are named. `DataSourceRequestModels` (162) and `DataSourceRowResults` (56) fall
    under "the services and protocols that use `ParserSettings` today".
  - What is left outside: step and source configs (a stated non-goal), request, model and fetch bodies (D9, D10), and a
    few reads inside `Try`. None is a stored row copy whose failure breaks a page. Three small ones are in the notes.
- **`ParserSettings` can become private.** Its only users outside persistence are the two files above. The webhook reader
  has its own settings.
- **D4.** `newDatasetSourceAction` has one caller, `rewriteUpsertTargetAction`, whose result type is already
  `DBIO[Either[String, Unit]]`. The dataset insert and the step rewrite come after the check, so a `Left` leaves nothing.
- **D6.** `DatasetSchemaMigration.planField` counts retype failures through `validateValue`, so "before the retype count"
  is needed, and it is stated.
- **The MODIFIED requirement**, diffed against `openspec/specs/dataset-schema-validation/spec.md`: only the two intended
  sentences differ, and no scenario is lost.
- `openspec validate dataset-cells-read-back --strict`: valid, exit 0.
- **Coverage.** Both "Done when" items and every line of the brief map to a task: red first (1.x), writers (1.1), refusal
  text (2.3, 3.2), store table (3.5), repair (D6, D7, 3.3), no migration.

### Stated selection criterion

"what a dataset accepts can be read back; one rule; clear refusals; already stored U+FFFF is readable." (design.md, Goals)

### Prior change requests

- skeptic-design-1.md #1: "The number rule accepts numbers that a pipeline run cannot read back, and the spec says it can."
  - "(a) decide on purpose about numbers with no finite `Double`" — RESOLVED (D1, `numberFits`; `1e-390` stated)
  - "(b) restate the read-back promise so it is true" — RESOLVED (spec: "a pipeline run SHALL read a number as its nearest
    double")
  - "(c) fix the `1e399` scenario, the refusal text and the boundary values in 3.1 to match" — RESOLVED (spec, D2, task 3.1)
- skeptic-design-1.md #2: "D4 leaves its main choice open, and the code already answers it."
  - "State that this path checks storability only, before inference, with the same `row N: field 'x' — ...` text from one
    shared renderer." — RESOLVED (D4)
  - "Task 2.5 and a test must pin that a first run with a mixed column and with an object cell still creates the dataset."
    — RESOLVED (tasks 2.5, 3.3b)
- skeptic-design-1.md #3: "D5's reader list misses two stored copies of values that D2 now accepts."
  - "`patch_set_applications.edits`" — RESOLVED (now by D5's rule for the whole persistence package; task 2.2)
  - "`panels.form_config`" — RESOLVED (same rule)
  - "the `JsonParser(schemaText)` calls in `PatchSetApplyService` (260, 341) and `PatchSetUndoDatasetLaterWork` (48)" —
    RESOLVED (named in D5)
  - "Add a test for undo of a dataset create whose default is `1e150`, and for a form with a `1e150` initial value." —
    RESOLVED (task 3.3b)
- skeptic-design-1.md #4: "Numbers inside an object cell are not clearly covered." — RESOLVED (D1 "at EVERY depth", spec
  scenario, task 3.1)
- skeptic-design-1.md #5: "A stored bad default is written into new rows without a check." — RESOLVED (D2, spec scenario,
  tasks 2.3 and 3.3)
- skeptic-design-1.md #6: "The spec delta contradicts the requirement it leaves in place." — RESOLVED (MODIFIED entry,
  diffed above)
- skeptic-design-2.md #1: "A U+FFFF typed or pasted in the app never reaches the new rule, so the promised refusal is not what
  a user sees."
  - "a design decision for request bodies" — RESOLVED (D9)
  - "the multipart `values` part parsed through it, with a parse failure as a `400` that logs no body" — RESOLVED (D9, task
    2.6b)
  - "State which routes get it (patch-set apply and other JSON creates of a dataset included, or why not)." — RESOLVED (D9)
  - "Tasks 1.2 and 3.2 must send BOTH forms, raw and escaped." — RESOLVED (tasks 1.2b, 3.2)
- skeptic-design-2.md #2: "The same gap makes the `node-snapshot-persistence` promise false."
  - "either escape at these four parses (check it against the parse-size estimate in `RestRequestIssuer.decode`), or limit the
    requirement to rows that were fetched and report the rest as a follow-up" — RESOLVED (second option: D10, the spec's
    "rows a source read handed over", proposal Non-goals)
  - "In both cases D8 must list the raw and the escaped result separately for REST, S3 and GCS" — RESOLVED (D8)
  - "task 1.3 and 3.5 must probe both" — RESOLVED (task 1.3; task 3.5 follows D8)
- skeptic-design-3.md #1: "D10's escape uses up to about 2.5 times the memory the REST read has reserved."
  - "say how the growth is bounded at each of the four parses" — RESOLVED (no longer applies: D10 does not escape there)
  - "add the "one wide character, then all U+FFFF" shape to `DefaultReadHeapSpec`" — RESOLVED (no longer applies, same reason)
- skeptic-design-4.md #1: "D5 makes rows and column names with U+FFFF readable, and the AI features then save them where they
  cannot be read back."
  - "add the transcript's `deserialize`, `api_history` and `display_turns` to D5's list and to task 2.2" — RESOLVED
    (`deserialize` is named in D5; the two columns are read under `infrastructure/persistence`, so the package rule and its
    guard spec cover them; task 2.2)
  - "add tests: a transcript whose tool result quotes a U+FFFF cell, and an authoring conversation whose first message holds a
    U+FFFF column name, each saved and then read and continued" — RESOLVED (task 3.3b)
  - "extend task 1.1 (or 3.5) with a list of the places that store a copy of row values or column names after reading them,
    each with its reader, in `stores.md`" — RESOLVED (D5's closing rule and task 2.2: derived from the code, a missing
    reader is added and fixed)

### Criterion drift

Unchanged: the Goals sentence is the one rounds 1 to 4 recorded.

### Verdict: CONFIRM

### Non-blocking notes

- For the executor's derived list, three readers that degrade quietly and are outside persistence:
  - `api/routes/pipelines/PipelineRunNotifyBus.scala:167`: a run error can name a column (`mapWriteBackRows` prints
    undeclared names). With U+FFFF in that name the event is dropped on other instances, and the whole payload is logged.
    It is a transient copy, not a stored row. `StoredJson.parse` there is a one-line fix.
  - `services/assistant/AssistantProposalOutcomeService.scala:221-222`: `links` and `notes` are `jsonb`, read inside `Try`, so
    a bad one shows as empty.
  - `services/patchsets/PatchSetPipelineDefinition.scala:117`: an alert condition, read inside `Try`, falls back to text.
- The guard spec needs its own positive control (task 3.4): put one plain `parseJson` into a persistence file and see it
  fail, and print how many files it scanned. It should look at code, not comments.
- `StoredJson.parse` and D9's request escape differ on purpose (odd backslash run, cap of 1,000). Keep the request rules in
  the unmarshaller, so stored text never meets the cap.
