## Context

- `dataset_rows.data`, `data_sources.dataset_schema`, `data_sources.inferred_schema`, `node_snapshots.data` and
  `node_payload_history.rows` are `jsonb`. Postgres writes jsonb text with U+FFFF raw and every number in full
  (`1e500` is 501 characters). `webhook_payloads.rows` is `text`.
- Readers parse with spray. It takes a raw U+FFFF as end of input. `StoredJson.ParserSettings` allows 400 characters a
  number, which covers every `Double`. `dataset_schema` is read with spray's default limit, 100.
- HEL-604's rule is in `WebhookPayloadReader`: `storableText` (no U+0000, U+FFFF or unpaired surrogate), `storable` (the
  same over a value's names and strings), and a parse-back of the exact stored text for everything else (numbers).
- `DatasetRowValidator` is the one validator of dataset rows. Create, refresh, append, replace, row edit, form submit
  (counter and file forms included) and a pipeline write into an existing dataset all reach it. A pipeline write that
  creates a new dataset (`newDatasetSourceAction`) does not.

## Goals / Non-Goals

**Goals:** what a dataset accepts can be read back; one rule; clear refusals; already stored U+FFFF is readable.
**Non-Goals:** migration, clean-up, non-row text.

## Decisions

**D1. One rule, in `domain/model/StorableJson`.** `storableText` and the walk over a value move there unchanged from
`WebhookPayloadReader`, which calls them (`WebhookPayloads` too). The number half differs by column type, so the walk
takes a number test: always true for a webhook delivery (its column is `text`, and its parse-back covers numbers), and
for a dataset cell `numberFits`. The dataset walk applies both tests at EVERY depth, so `{"sizeBytes": 1e500}` in a
file cell is refused too. `numberFits` holds when both are true:
- the written-out form is at most `StoredJson.MaxNumberChars` (400, the constant the reader's settings are built from);
- the nearest `Double` is finite. A run and the browser both read numbers as doubles: `1e399` would silently become null
  in a run, and an edit in the grid would save null. This is stricter than the webhook store, whose behaviour stays
  (recorded in `stores.md`). A tiny number (`1e-390`) is accepted; a run reads it as the nearest double, 0.
The length check runs first. Zero is its own case: jsonb writes `0e500` as `0` but `0e-500` with 500 decimals.
The length MUST be computed from precision, scale and sign, never with `toPlainString`: `1e2000000000` would allocate
gigabytes. Integer arithmetic on scale is done in `Long`. A test pins the formula to the real jsonb text length and to
the reader on both sides of the limit.
*Alternative:* render the jsonb text and parse it back, as HEL-604 does. Rejected: rendering is the allocation above.

**D2. The check runs first in `DatasetRowValidator.validateValue`,** before the type check, so no code computes on an
extreme number (`remainder` in `isIntegral` on `1e-2000000000`). That covers cells, defaults, and form config options and
initial values at one point. The binary-ref object of a file cell is walked, names included. Reasons:
- characters: `contains a character that cannot be stored (U+0000, U+FFFF or an unpaired surrogate)`
- number: `is a number that cannot be stored (too large, or over 400 characters when written out in full)`

A missing cell is filled from the declared default without a check today. The filled value gets the same check, because
a default stored before this change becomes readable with D5: the write is refused with `default <reason>`, and a schema
change that replaces the default repairs it.
The reasons go into the existing templates, so a refused cell reads `row 0: field 'x' — contains a character ...` and a default
`field 'x' — default contains a character ...`. Status `400`, as every other dataset validation answer (HEL-604's `422`
belongs to the webhook route). `FormSchemaConsistency.checkOptions` must not print a value refused for this reason.

**D3. Field names.** A name goes into both schema columns. Create, refresh and schema change refuse a name `storableText`
refuses, with `400`: `field <position>: the name contains a character that cannot be stored (...)`, position from 1; the
name is not quoted. (The existing refusal of a write-back column the target does not declare keeps naming it: a name is
not a value.) One helper on `DatasetRowValidator`, called where defaults are validated today.

**D4. Pipeline write into a new dataset.** `newDatasetSourceAction` checks its names (D3) and the storability of its cells, before
it infers anything, and returns `Left(message)`; `rewriteUpsertTargetAction` passes it on, which rolls the whole write
back and fails the run, as for an existing target. It checks storability ONLY, through a function on
`DatasetRowValidator` that uses the same row and field renderer: `validate` would refuse columns that are stored today
(number and string in one column, and object cells, are declared `string`). Tests pin that both still create the dataset.

**D5. Reading U+FFFF.** `StoredJson.parse(text)` replaces a raw U+FFFF with its six-character escape and parses with
`ParserSettings`. In jsonb text the character can only be inside a string, so the replacement is exact. It allocates only
when the character is present. The rule is not a list: EVERY parse of stored JSON text under `infrastructure/persistence`
goes through it, and a source guard spec fails on a plain `parseJson` or `JsonParser(` there. The reason: values and names
that become readable are copied onward (the undo journal, form configs, authoring history), and a copy with a plain reader
would become the next unreadable row; a journal with a default of `1e150` would break undo. `dataset_schema` has one
`parseDeclaration` on top. Outside that package, the readers of stored copies are:
- `AssistantConversationService.deserialize` (the transcript blob: a tool result quotes sample rows);
- the `JsonParser(schemaText)` calls in `PatchSetApplyService` and `PatchSetUndoDatasetLaterWork`;
- the services and protocols that use `ParserSettings` today.
The executor re-derives that second list from the code: every writer of a value or a column name that was read from a
store, with its reader, in `stores.md`; a reader found missing is added here and fixed.
Step configs and Output configs that name a column holding U+FFFF stay as they are (non-goal; reported).
This makes a cell or a saved row that is already stored readable, so
a user can see and fix it, and it is the fix for run rows: the character comes from the user's REST, SQL or file data,
and failing their run over it would be worse than showing it. `ParserSettings` becomes private so nothing can bypass
the escape. The webhook store refuses the character, so its reader is unchanged.
Writes are still refused (D2): that is the ticket's rule, and other readers of the row (exports, clients) need not cope.

**D6. A schema change over an already stored U+FFFF cell.** After D5 the rows parse, and `persistMigrationAction`'s
safety net would throw (`500`). `DatasetSchemaMigration.plan` rejects a kept field whose cells include an unstorable
value, as a `409` data-integrity rejection: `<n> existing row(s) hold a value that cannot be stored; edit or delete them
first`. Dropping the field with `confirmDrop` stays possible, and is one way to repair. The check runs for every kept
field, retyped or not, before the retype count.

**D7. Already stored extreme numbers.** Not readable after this change either; the limit protects the parser. The executor
finds out live what a user can do with such a source (replace all rows, delete the source) and writes it in `stores.md`
with the smallest way out as a proposal, not built here.

**D9. A raw U+FFFF in a request.** Browsers send the character raw, and spray then fails on the body before any dataset
code runs: `400 The request body is not valid JSON.`, with no row or column. The bodies that hold dataset values are parsed
through the same escape as D5, so D2 and D3 answer: rows append and replace, row edit, schema change, dataset refresh,
dataset create, and the form submit, JSON and the multipart `values` part. One unmarshaller, used at those routes only.
A body of any other kind (a REST source create, a step, a dashboard, a patch set, a proposal with an inline dataset) keeps
today's `400`: its text goes to stores that cannot read the character back, so letting it in would create the fault this
ticket removes. Where one create route takes several kinds, only a dataset body gets the escape.
The multipart `values` part throws today on any bad JSON (`500`, and the logged exception quotes the text). A part that
does not parse, or is not an object, becomes the same `400` as a bad JSON body, and nothing of it is logged.

The escape makes a text longer, so a request body with more than 1,000 raw U+FFFF is not escaped and keeps today's `400`.
A raw U+FFFF after an odd run of backslashes is not JSON and is left alone, so it still fails to parse. The unmarshaller
keeps rejecting an empty body as today's does: a CSV refresh sends none.
Stored text (D5) needs no cap: it is escaped one stored value (row, payload, document) at a time, which its writer already limits, and the longer
copy is garbage once parsed.

**D10. A raw U+FFFF in fetched data stays a failed fetch.** The REST response parse and the JSON, NDJSON and Parquet row
parsers fail the whole fetch on a raw U+FFFF. Nothing is stored and earlier rows are kept. Escaping there grows the body a
remote server chose past the memory reserved for it (design review round 3 measured 88 to 96 MB against 34), so a fix
belongs with that accounting. It is recorded in `stores.md` and reported as a follow-up. A source that sends the
character as an escape, and SQL and CSV text, do reach a run, and D5 covers them.

**D8. `stores.md`.** One row per store or read path, the raw and the escaped form apart: REST, SQL, CSV, GCS, S3, `node_snapshots`, `node_payload_history`,
Output history and alerts, `inferred_schema`, pipeline runs' source schema. For each: is it stored, U+FFFF result, extreme
number result, U+0000 result, before and after, how it was observed (a test name or a command). Observed, not reasoned;
where a store cannot be probed locally (S3, GCS) use the code path below the fetch and say so.

## Risks / Trade-offs

- [A run that wrote U+0000 or a lone surrogate into a dataset now fails] → U+0000 already failed inside Postgres; a lone
  surrogate was silently changed. Same rule as HEL-604.
- [HEL-606 edits `WebhookPayloadReader` in an open branch] → the edit there is a move of two functions and its call sites.
- [Cost] → one linear scan of text that is rendered to JSON right after.

## Planner Notes

- Self-approved: fixing U+FFFF on the read side for run rows and stored schemas (D5). The driver's brief allows small
  fixes of the same cause.
- Self-approved: refusing field names and defaults, which the ticket does not name. The same fault there breaks the
  source page and is worse than one cell.
