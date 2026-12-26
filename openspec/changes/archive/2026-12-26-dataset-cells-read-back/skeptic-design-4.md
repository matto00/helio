## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at 92dcc42bf55baaf23b767e3e7d27f3cdebdd0295 (no code on the branch). `prior-reports.sh`: `READY count=3`.
Paths are under `backend/src/main/scala/com/helio/` unless they say otherwise.

### What I verified (with evidence)

- **D10 now leaves fetched data alone.** The memory problem of round 3 is gone with the fetch escape. Proposal, the
  `node-snapshot-persistence` scenario ("written as an escape") and task 1.3 all agree with it.
- **D9 can be built as written.** The create dispatch in `DataSourceRoutes.createStaticRoute` sees `type` after the parse, so
  it can keep today's `400` for other kinds. Refresh falls through on an empty body as D9 says. The cap of 1,000 is in
  the spec and in task 3.2.
- **D5's claim that stored text needs no cap holds for the large readers.** Payload history stores at most 1 MiB by default
  (`PayloadHistoryConfig.scala:39`). `inferred_schema` is normally streamed without spray (`DataSourceStoredSchemaOps`), so
  the priced reads do not change. Snapshot rows are parsed one by one.
- **D4, D6 against the code.** Still right: `rewriteUpsertTargetAction` can pass a `Left` on, and `DatasetSchemaMigration`
  line 119 counts retype failures through `validateValue`, so D6's order is needed.
- `openspec validate dataset-cells-read-back --strict`: valid, exit 0.
- **What happens to rows after D5 makes them readable (new).** They are copied into two stores that D5 does not list. See
  change request 1. Probe (jshell, spray-json 1.3.6), a tool result that quotes a row holding U+FFFF, printed and parsed back:

  ```
  printer keeps it raw: true
  FAILS spray.json.JsonParser$ParsingException
  control parsed            (same text with another character)
  escaped equal: true       (D5's replacement gives the original back)
  ```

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
  - "`patch_set_applications.edits`" — RESOLVED (D5, task 2.2)
  - "`panels.form_config`" — RESOLVED (D5, task 2.2)
  - "the `JsonParser(schemaText)` calls in `PatchSetApplyService` (260, 341) and `PatchSetUndoDatasetLaterWork` (48)" —
    RESOLVED (D5)
  - "Add a test for undo of a dataset create whose default is `1e150`, and for a form with a `1e150` initial value." —
    RESOLVED (task 3.3b)
- skeptic-design-1.md #4: "Numbers inside an object cell are not clearly covered." — RESOLVED (D1 "at EVERY depth", spec
  scenario, task 3.1)
- skeptic-design-1.md #5: "A stored bad default is written into new rows without a check." — RESOLVED (D2, spec scenario,
  tasks 2.3 and 3.3)
- skeptic-design-1.md #6: "The spec delta contradicts the requirement it leaves in place." — RESOLVED (MODIFIED entry)
- skeptic-design-2.md #1: "A U+FFFF typed or pasted in the app never reaches the new rule, so the promised refusal is not what
  a user sees."
  - "a design decision for request bodies" — RESOLVED (D9)
  - "the multipart `values` part parsed through it, with a parse failure as a `400` that logs no body" — RESOLVED (D9, task
    2.6b)
  - "State which routes get it (patch-set apply and other JSON creates of a dataset included, or why not)." — RESOLVED (D9)
  - "Tasks 1.2 and 3.2 must send BOTH forms, raw and escaped." — RESOLVED (tasks 1.2b, 3.2)
- skeptic-design-2.md #2: "The same gap makes the `node-snapshot-persistence` promise false."
  - "either escape at these four parses (check it against the parse-size estimate in `RestRequestIssuer.decode`), or limit the
    requirement to rows that were fetched and report the rest as a follow-up" — RESOLVED (the second option: D10, the spec's
    "rows a source read handed over", proposal Non-goals)
  - "In both cases D8 must list the raw and the escaped result separately for REST, S3 and GCS" — RESOLVED (D8)
  - "task 1.3 and 3.5 must probe both" — RESOLVED (task 1.3 has the escaped form for REST and the raw one for SQL and CSV;
    task 3.5 follows D8, which keeps the raw and the escaped form apart)
- skeptic-design-3.md #1: "D10's escape uses up to about 2.5 times the memory the REST read has reserved."
  - "say how the growth is bounded at each of the four parses" — RESOLVED (no longer applies: D10 does not escape there, so
    nothing grows; the growth is recorded as the reason, and a fix is reported as a follow-up)
  - "add the "one wide character, then all U+FFFF" shape to `DefaultReadHeapSpec`" — RESOLVED (no longer applies, same reason)

### Criterion drift

Unchanged: the Goals sentence is the one rounds 1 to 3 recorded.

### Verdict: REFUTE

One narrow gap. It is a fault the plan would introduce, of the same kind as round 1's request 3.

### Change Requests

1. **D5 makes rows and column names with U+FFFF readable, and the AI features then save them where they cannot be read back.**
   Today the row or schema read fails first, so nothing is saved. After D5:
   - **Assistant conversations.** `AssistantToolExecutor.executeGetResource` returns an Output's detail, built by
     `WorkspaceContextEntryOps.toDataTypeEntry` with `sampleRows` and `columnStats.exampleValues` from `node_snapshots`. That
     tool result is part of the transcript. `AssistantConversationService.serialize` writes it raw, and `deserialize`
     (line 196) is a plain `parseJson`. `get` and append both call `deserialize`, so the whole conversation can never be
     opened or continued again.
   - **Dashboard authoring and refinement.** The first user message holds the column names of every Output
     (`DashboardAuthoringPrompt.groundingSection`, and the same in `RefinementPrompt`). A name with U+FFFF goes into
     `api_history`, and `apiHistoryColumnType` (`AuthoringConversationRepository.scala:139`) is a plain `parseJson`. D5 names
     only `latest_patch_set` and `latest_proposal` of that table. `findById` reads the whole row, so reopening or
     continuing the conversation fails.

   Required:
   - add the transcript's `deserialize`, `api_history` and `display_turns` to D5's list and to task 2.2;
   - add tests: a transcript whose tool result quotes a U+FFFF cell, and an authoring conversation whose first message holds
     a U+FFFF column name, each saved and then read and continued;
   - extend task 1.1 (or 3.5) with a list of the places that store a copy of row values or column names after reading them,
     each with its reader, in `stores.md`. This is the third reader found after the list was called complete, so the
     executor should derive the list from the code, not from D5.

### Non-blocking notes

- D5 says its text is "one row or one payload at a time". The patch-set journal, `outputs.schema` and (after request 1) a
  transcript are neither. Say "one stored value at a time".
- `AssistantService.scala:248` and `AssistantStopMessages.scala:32` parse tool results inside `Try` and fall back, so they
  do not fail. They could use `StoredJson.parse`, but need not.
