## Context

See ticket.md and HEL-2212's archived design (`openspec/changes/archive/2026-12-21-bound-same-hash-json-names/`,
D1, D5, D8, D8a) and HEL-2222's (`archive/2026-12-22-keep-value-keyed-steps-linear/`, D1). Facts relied on, re-checked
in task 1.1: spray-json 1.3.6 parses an object into a `TreeMap` (safe); `.map`/`.collect`/`toMap` on a value typed
`Map`, and spray's `mapFormat`, build an immutable `HashMap`, whose collision node is linear, so n names with one
hash code cost n^2; Scala mutable hashed collections (`distinct`, `groupBy`'s builder, `mutable.*`) are also slow on
names that only share a bucket (D8a: 65,536 names, 1.1 s); `SourceReadLimits.tooManySameHash` is itself linear
(TreeSet per hash code, `java.util.HashMap` outer). Default `max-content-length` is 8 MB (application.conf sets none).

## Goals / Non-Goals

Goals: every request-body site that hashes caller-chosen names is listed and bounded; refusals use the route's existing status for a bad config or body (400, or 422 where D7 says) in the route's
own error shape with no name; ordinary requests unchanged. Non-goals: proposal.md.

## Decisions

**D1. Refuse on write, per HEL-2212 D1; not a linear map.** Most of these names become keys of a pipeline row (rename
and cast targets, group keys, lookup columns, fill-null columns, a dataset's declared columns, draft-preview frames)
or of something rebuilt on every run, and rows are Scala hashed maps in every step. A non-degrading map at the decode
site would only move the cost to every row of every run (HEL-2212 D1's argument). HEL-2222 chose linear structures for
cell VALUES because refusing values refuses real data (codes); request names have no such case: nine names with one
hash code do not occur by chance (HEL-2212 measurements: every 3-character alphanumeric name reaches 9 only at
238,328 names). Header and parameter names are not row keys, but no HTTP API uses nine such names, and one rule for
every request name is simpler to state and test. The limit is the shared `SourceReadLimits.MaxSameHashNames` (8),
checked by `SourceReadLimits.tooManySameHash`, never a new constant.

**D2. Where the check lives: each write family's existing validation, not one body-wide pre-scan.** There is no shared
unmarshal point: about 101 `entity(as[...])` sites mix `SprayJsonSupport` in separately (ApiRoutesTree.scala:105-113
only wraps CORS and handlers). A body-wide directive would parse every body twice (up to 8 MB) and cannot tell a name
list from a value list. So each family checks its own name collections, at its single existing choke point:
- step configs: ONE union per config of every object key and every string leaf anywhere in the config JSON (rename
  targets are object values, aggregate `groupBy` names and `aggregations[].alias` are string fields inside objects,
  so keys and string arrays alone miss names; skeptic-design-1 CR1). String values are included on purpose: nine
  exact same-hash strings never occur by chance (D1), no config value list could plausibly hold them
  (FilterCondition has a single `value`), and one rule per config keeps future fields covered. The check runs FIRST in
  `PipelineStep.rawConfigProblem` (PipelineStep.scala:329-330), the `StepConfigWritePolicy.ClientWrite` path, BEFORE
  `validateRawConfig` decodes the config. It is NOT in `validateRawConfig`: analyze, the run gates and
  `StepConfigWritePolicy.RestorePriorStored` (patch-set undo/rollback, draft-save undo) call that, and stored configs
  must not start failing (D3). RestorePriorStored does not run the check. Callers covered through ClientWrite:
  PipelineStepWriteChecks:53,162 (step create, update, patch sets), DraftStepConfigs:50 (draft save),
  PipelineCreatePreflight:157, ProposalStructureOps:160, and PipelineStepWrites:168 (duplicate step). Duplicate runs
  `rawConfigProblem` on the ENCODED STORED config of the step being copied (HEL-1476 D1: "a legacy/invalid row cannot
  be copied past" the strict write check). Duplicate is a WRITE of a new row, not a stored read, so it refuses such a
  legacy step with that route's existing 422, consistent with HEL-1476 D1; the source step itself still reads, runs
  and restores (C1 covers reads only). A spec covers it (task 1.3);
- draft-preview step configs (skeptic CR4a): DraftPreviewStepDecoder:17-30 decodes up to 50 caller configs on the
  tolerant read path and runs them; it is a request, not a stored read, so it applies the same per-config check
  before `stepRepo.domainOf`, refusing with the decoder's existing inline `ServiceError.BadRequest` (:27-30);
- REST source configs: source create, config edit, infer/test/preview and proposal inline sources (`headers`,
  `parameters`, `fieldOverrides` names), where the source-config validation already runs;
- static dataset create (skeptic CR4b): `DataSourceService.validateStatic`/`createStatic`
  (DataSourceService.scala:176,264-295, also the proposal dry run) checks the declared column names, so a dataset is
  refused at write and not only at run time (EnginePreReadOps:80);
- Output `fieldMapping` (OutputFieldMappingCheck / OutputConfigValidation), dataset schema edit
  (DataSourceSchemaOps / DatasetSchemaMigration), form panel config (FormPanel write validation) and the multipart
  part names at PanelRoutes:184, draft-preview frames (DraftPreviewRequestDecoder / DraftPreviewCells, through the
  decoder's `bad()`), pipeline-shape params (ExpandPipelineShapeRequest).
Each check runs on the names BEFORE any hashed collection of them is built (on `obj.fields.keys` or on a walk of the
parsed JSON, which is sorted), and its own work is linear (`tooManySameHash`).

**D3. Decoders build nothing that degrades, and stored reads never start failing.** The same decoders also run when a
stored row is read (DataSourceConfigCodec:20 via DataSourceRepository.rowToDomain; PipelineStepRepository:169;
ColumnSchemaInference:26,33 on every analyze). They do not refuse (a list or get of an existing resource must keep
working). Instead, ONLY when `tooManySameHash(obj.fields.keys)` is true, the map they build is an immutable `TreeMap`
(string order, a logarithm per operation whatever the hash codes), typed as the same `Map[String, String]`; otherwise
today's construction is kept unchanged. Building a TreeMap always would change ordinary behaviour: for 5 or more
entries today's map iterates in HashMap order, `RenameStep.apply` (RenameStep.scala:61-67) folds renames in that
order, so chained or swapped renames would give different rows, and the ephemeral REST path sends headers in map
order (RestRequestComposer:191) (skeptic-design-1 CR5). This covers the spray `mapFormat` in the two `jsonFormat16`
REST formats and `PipelineProposalProtocol` (one shared helper format for `Map[String,String]` fields),
`StepCodecUtil.stringMap`, and the `convertTo[Map[String,String]]` in ColumnSchemaInference. On the wire the same
decode happens inside `entity(as[...])` before the service check, so a refused body also never builds a degrading
map. Encoding (writing JSON) is unchanged. A stored config that already holds such names (only possible before this
change, or by a direct DB write) decodes in a logarithm per name and is not refused; per-row rename/cast on it remains
the accepted residual (Risks).

**D4. Name lists stop using Scala mutable hashed collections (HEL-2212 D8a).** `tooManySameHash` only catches equal
hash codes; names that share a bucket with different codes pass it and are still slow in `distinct`, `groupBy` and
`mutable.*`. Every such call over a config's or request's names is changed to `DistinctNames.of` (first-seen order) or
a `java.util` collection, with the same results and order. Immutable `toSet`/`toMap`/`zip(..).toMap` use all 32 bits,
so after D2's check they are safe and are left alone. Sites (task 1.1 re-derives and reports any missing):
LookupStep:92-94; MultiInputSchemaInference:46; AnalyzeSchemaWarnings:148,248; FillNullStep:143;
StepSchemaInference:76; AnalyzeWithAiConfig:71; DatasetSchemaMigration:53 (`groupBy(identity)`); FormPanel:333 and
FormSubmission/FormSchemaConsistency groupBy/distinct; PivotMatrixShape:128, SingleRowShape:138, TimeSeriesShape:162;
OutputBindingSpec:200 (`values.distinct`); OutputRowsQueryParsing:77 (bounded by the URI length; changed only if
trivial). ColumnSchemaInference:18-19's `Vector.contains` per field (quadratic with any names) becomes one set lookup.

**D5. Site table (Explore pass on ed3de9e81; task 1.1 confirms each line and the routes reaching it).**

| Class | Site | Reached by | Stored? | D |
| -- | -- | -- | -- | -- |
| A map | REST `headers`/`parameters` (DataSourceProtocol:49, DataSourceConfigCodec:20, SourceConfigPayloads:45,55, RestRequestComposer:135-143,191) | POST /api/sources, PATCH config, infer/test/preview, AssistantToolExecutor:206 | yes | D2+D3 |
| A map | proposal REST `headers`/`parameters` (PipelineProposalProtocol:59,63) | validate/apply-proposal | becomes a source | D2+D3 |
| A map | `rename.renames`, `cast.casts` (StepCodecUtil.stringMap:162; ColumnSchemaInference:26,33) | step writes, drafts, patch sets, proposals | yes | D2+D3 |
| A map | Output `fieldMapping` (OutputFieldMappingCheck:24, OutputConfigValidation:205, OutputBindingSpec:167,200) | POST outputs, PATCH output | yes | D2+D4 |
| B list | source `fieldOverrides` (SourceService:247,321, DataSourceCsvTextCreateOps:59) | POST /api/sources | no | D2 |
| B list | dataset declared schema (DatasetSchemaMigration:53-155) | PUT /api/data-sources/:id/schema | yes | D2+D4 |
| B list | static dataset create columns (DataSourceService:176,264-295) | POST dataset source, proposal dry run | yes | D2 |
| A/B | draft-preview step configs (DraftPreviewStepDecoder:17-30) | POST draft-preview | no (run) | D2 |
| B list | form panel fields (FormPanel:333, FormSubmission:62-175, PanelRoutes:184-186) | POST /api/panels, submit | yes | D2+D4 |
| B list | step column lists: lookup, select, fillNull, analyzeWithAi, aggregate/groupby/pivot/unpivot keys | step writes | yes | D2+D4 |
| B list | shape params (PivotMatrixShape, SingleRowShape, TimeSeriesShape) | expand-shape | no | D2+D4 |
| C rows | draft-preview frames (DraftPreviewCells:32-43, DraftPreviewRequestDecoder:174) | POST draft-preview | no | D2 |
| D ids | caller-chosen client ids (PipelineCreatePreflight, ProposalStructureOps, DraftDiff, ...) | proposals, drafts | no | D6 |

**D6. Client ids (decided).** Only draft preview caps them (64 chars, `MaxSteps` 50). Proposals, pipeline create and
draft save have no step-count cap (skeptic-design-1/2), so each gets the D2 check over its caller-chosen client ids
before any map of them is built (PipelineCreatePreflight:37,98, PipelineCreateDryRun:52, ProposalStructureOps:118,185,
PipelineProposalAnalyze:121, DraftDiff:93,126,163,206,311,329), refusing with that route's existing status for a bad
body (400 for drafts; the route's existing structure-error status elsewhere, named in task 1.1). DraftDiff:163's
`groupBy` (a mutable builder, slow on bucket-sharing ids, HEL-2212 D8a) becomes a D4 replacement with the same result.

**D7. Message and shape.** One new constant beside `HeaderSameHashMessage`, e.g. "Too many names in this request share
one hash code (more than 8 of them); rename some of them". It must NOT start with `HeaderSameHashPrefix`, so the
read-limit classifier (`isHeaderRowLimit`/`isLimitError`) never maps it to a read-limit status (task 1.1 verifies).
The body is always the plain `ErrorResponse {message}` (ServiceResponse.scala:111). The STATUS is each route's
existing status for a config problem found by the same check, so no route gains a second status for the same kind of
error (skeptic-design-2 CR1, option (a)):
- `422` (`ServiceError.UnprocessableEntity`) where `rawConfigProblem` already answers 422: step create and update and
  patch sets (PipelineStepWriteChecks:54,163), pipeline create (PipelineCreatePreflight:158), proposals
  (ProposalStructureOps:161), duplicate step (PipelineStepWrites:169);
- `400` (`ServiceError.BadRequest`, ServiceResponse.scala:138) for draft save (DraftStepConfigs:51), draft preview
  (DraftPreviewStepDecoder:27-30, DraftPreviewRequestDecoder:17), and every non-step family (sources, datasets,
  outputs, form panels), which already refuse bad bodies with 400. Shape expand is the exception, by the same
  route-existing-status rule: `PipelineShapeService.expand` already answers its bad params with `422`
  (`UnprocessableEntity`), so a same-hash params refusal is `422` too (implemented and pinned in
  `ShapeSameHashRoutesSpec`; corrected in cycle 2, the first text listed shapes under 400).
Task 1.1 confirms each status before the boundary specs pin it. `StepConfigErrorResponse` (the 422 run-failure body of
`StepConfigInvalid`) is NOT used. Where a check can only run inside a spray format (none
planned), it would use `curatedDecodeError`, which TopLevelErrorHandlers:68-88 turns into the same `ErrorResponse`. helio-api-contract SKILL.md gains one line; `schemas/`
changes only if a schema documents an error enum for these routes.

**D8. Measurement (red first).** One probe spec per site class (A: rename step create and REST source create; B:
dataset schema edit and select/lookup columns; C: draft-preview frame), pattern HEL-2212's `SameHashPreviewRoutesSpec`
and `CpuTime`/`SameHashNames` test support: 16,000 same-hash names, CPU measured on main (red: about the ticket's
0.9 s) and after (a refusal in milliseconds); a bucket-sharing variant (different hash codes, one bucket) for D4 sites.
Also red first: draft-preview step configs and static dataset create (D2), and a STORED config holding more than 8
same-hash names (written past the check by a direct repository/DB insert in the spec), then read through GET, analyze,
a run and a draft undo: red is the CPU on main, green is a decode in milliseconds with no refusal, so task 5.2's D3
mutation has a spec to turn red. Boundary specs (8 accepted, 9 refused) cover rename targets and aggregate `groupBy`
names and aliases. An order regression spec: a rename of 5 or more entries containing a chain (`a->b, b->c`) and a
swap gives the same rows before and after. Red runs are committed as raw runner output (`.txt`) before implementation.

## Risks / Trade-offs

- A stored config created before this change with crafted names still costs time per run (rows are hashed maps) →
  only reachable by a caller who already sent it; decoding it is safe (D3) and the next write that changes the config, or a duplicate, refuses it. The same
  holds for a legacy REST source's header map, which RestRequestComposer:135-143 rebuilds on every run.
- One rule per step config also refuses nine same-hash strings among its string values → never by chance (D1).
- A count cap on REST `headers` (like `ConnectorHeaders.MaxHeaders` = 20) would be a simpler second bound; not added,
  because it would refuse ordinary sources the same-hash rule accepts.
- New name-keyed request fields can bring the problem back → the check is per write family, over the whole config
  JSON for steps; the helper's comment says when to use it.

## Migration Plan

None. Revert the commit to roll back.

## Planner Notes

- Self-approved: refusal over linear maps (D1); per-family checks over a body-wide pre-scan (D2); TreeMap decoders
  (D3). No new dependency, no API break for ordinary requests, scope stays the ticket's (request bodies only).
- The driver's claims (HEL-2212 and HEL-2222 commits, the four named site kinds) were verified in
  `.concertino/runs/HEL-2221/evidence/premise-validation.md` (main checkout); the 0.9 s figure is reproduced in task 1.2.
- Round 1 design gate (skeptic-design-1.md) REFUTE: CR1-CR6 addressed in D2, D3, D5, D7, D8 and tasks.
- Round 2 (skeptic-design-2.md) REFUTE: CR1 (422 vs 400) resolved by option (a) in D7; CR2 duplicate refuses (D2);
  CR3 draft-save client ids (D6).

Note (final gate round 1): `analyze-proposal` checks ONE union across all steps' configs and every inline static root's column names (`ProposalClientIds.checkAnalyze`), which is intentionally stricter than validate and apply's per-config check: nine colliding strings in one proposal are never accidental, and the analyze route builds one schema from all of them.
