## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed tree: ed3de9e817d526f75b3065b17c3eec04ff837a70 (worktree HEAD, change dir untracked). Artifacts: ticket.md,
proposal.md, design.md, tasks.md, specs/request-name-limits/spec.md; driver brief p2221.txt; archived designs of
HEL-2212 (2026-12-21-bound-same-hash-json-names) and HEL-2222 (2026-12-22-keep-value-keyed-steps-linear).

### What I verified (with evidence)

- **D1 refusal vs linear map holds up.** HEL-2212 design D1 refuses because rows come out as hashed maps that every
  later step rebuilds. HEL-2222 D1 picks linear structures only because a value limit "would refuse legitimate data (a
  column of codes)". Rename/cast targets, group keys and declared columns become row keys, so the D1 argument carries
  over. Using the shared `MaxSameHashNames` (SourceReadLimits.scala:153) and `tooManySameHash` (:174-182, TreeSet per
  hash code with a java.util.HashMap outer map, linear) is correct.
- **The spray-json facts in the design's Context are true.** In the 1.3.6 sources jar, JsonParser.scala:100 builds
  objects as `TreeMap.empty[String, JsValue]`. CollectionFormats.scala:50-58 `mapFormat` maps through the static
  `Map`, which gives a HashMap for more than 4 entries. `StepCodecUtil.stringMap` (StepCodecUtil.scala:162-176) does
  the same with `o.fields.map`.
- **D3 "stored reads must not fail" matches the code.** PipelineServiceSupport throws IllegalStateException ("failed to
  decode persisted config") on a decode failure, so a refusing decoder would turn stored reads into 500s. The tolerant
  read and strict write split is real: `validateRawConfig` and `writeConfigProblem` at PipelineStep.scala:228-242, and
  `rawConfigProblem` at :329-330.
- **The step-config write choke point exists.** It is `StepConfigWritePolicy.problem`: `ClientWrite` calls
  `PipelineStep.rawConfigProblem`, and `RestorePriorStored` (patch-set undo and rollback, draft-save undo) calls only
  `validateRawConfig`. Its callers are PipelineStepWriteChecks:53,162, DraftStepConfigs:50,
  PipelineCreatePreflight and ProposalStructureOps.
- **Existing 400 shapes.** Step writes refuse with `ServiceError.BadRequest`, which is an `ErrorResponse` with status
  400 (PipelineStepWriteChecks:48-60,168; DraftStepConfigs:15,59). `StepConfigErrorResponse` exists only for
  `ServiceError.StepConfigInvalid`, which is a 422 (ServiceResponse.scala:87-91,145). Only
  `PipelineRunSupport.executionFailureError` (:39-41) emits it, on the run path. Draft preview refuses with
  `bad()`, which is `ServiceError.BadRequest` (DraftPreviewRequestDecoder.scala:17). It does not go through
  `curatedDecodeError`.
- **The classifier prefix is right.** `isHeaderRowLimit` matches `HeaderSameHashPrefix` = "Too many column names share
  one hash code" (SourceReadLimits.scala:157,161-162). D7's proposed text "Too many names in this request share..." does
  not start with it, so it stays out of `isLimitError`.
- **D5 spot-checks.** These sites exist as listed: DataSourceProtocol:49 / DataSourceConfigCodec:20 (`jsonFormat16`),
  PipelineProposalProtocol:59,63,181, SourceConfigPayloads:45,55, SourceService:247,321 (`fieldOverrides ... toMap`),
  ColumnSchemaInference:20,26,33, RestRequestComposer:135-143 (`resolveHeaderMapValues` rebuilds a fresh
  `Map.empty + ...`) and :191.
  - Bounded or not request maps: DraftPreview `lanes`/`sources` (capped at 8 each, DraftPreviewRequestDecoder:37-38,164),
    connector headers (`ConnectorHeaders.MaxHeaders` = 20), and `zoomLevels` (per-row upsert of a DashboardId).
  - D6: no step-count cap exists for proposals or pipeline create. The only `MaxSteps` is the draft preview's 50. D6's
    conditional rule therefore resolves to "add the check", which is acceptable.
- **D2 realism.** I found no config value list that could plausibly hold 9 same-hash strings. FilterCondition is
  `{field, operator, value: Option[String]}` (FilterStep.scala:15), AssertRule params are min/max/count, and every
  `stringArray` key is a column list (columns, fields, groupBy, idVars, index, keys, partitionBy, valueVars). D2 refuses
  no realistic request. The problem is that it misses names (CR1).

### Verdict: REFUTE

### Change Requests

1. **D2's step-config rule misses names held as string values, and that contradicts the plan's own spec.** D2 checks
   "every object's keys and every array of strings". Several sets of row-key names are neither:
   - `rename.renames` TARGETS are object values. They become row keys at RenameStep.scala:65-66
     (`(r - from) + (to -> r(from))`). The spec's third scenario ("rename ... new names include 9 ... refused") would
     therefore not be met.
   - `aggregate.groupBy` is `Vector[AggregateField]` objects `{name, type}`, and the `aggregations[].alias` names live
     in objects too (AggregateStep.scala:14,22,31,38-39). Both become row keys through
     `groupByFields.zip(keyValues).toMap` per group (:145) and `alias -> value` (:136,163).
   - Other single-name string fields (compute `column`, generatetext `outputField`, window and split output names, and
     so on) can stack up across a union or patch set. That case is lower risk.

   Fix D2, the spec requirement and task 2.2 one of two ways. Either check ONE union per config, covering every object
   key and every string leaf anywhere in the config JSON (the D1 argument already covers value strings: nine same-hash
   strings never occur by chance), or list per kind every config path that holds a name. Add aggregate (groupBy
   names and aliases) and rename targets to the 8/9 boundary specs in task 1.3.

2. **D7 and the spec give the wrong error body for step configs and draft preview.** Step-config write refusals today
   are `ServiceError.BadRequest`, an `ErrorResponse` with status 400 (PipelineStepWriteChecks:48-60,168;
   DraftStepConfigs:59). `StepConfigErrorResponse` is the 422 run-failure body of `StepConfigInvalid`
   (ServiceResponse.scala:87-91,145; PipelineRunSupport.scala:39-41), so a "400 with the step-config error body" cannot
   be built without inventing a new pairing. Draft-preview frame errors are `ServiceError.BadRequest` from
   DraftPreviewRequestDecoder (:17,104-106), not a `curatedDecodeError` through TopLevelErrorHandlers. Correct D7 and
   spec scenario 3 to `400` `ErrorResponse` through `ServiceError.BadRequest` for these families. This also matches
   ticket AC2's "existing `ErrorResponse` shape".

3. **Name the step-config choke point, where the check sits in it, and the policy split. These decide whether D3
   holds.** The check must go on the `StepConfigWritePolicy.ClientWrite` path (`PipelineStep.rawConfigProblem`,
   PipelineStep.scala:329-330, the `writeConfigProblem` side). It must not go in `validateRawConfig`. Analyze
   (`validateStepConfig`), the run gates and `RestorePriorStored` (patch-set undo and rollback, draft-save undo,
   StepConfigWritePolicy.scala:20) all call `validateRawConfig`, so putting the check there would make stored configs
   start failing, against D3 and the second spec requirement.

   `rawConfigProblem` also runs `validateRawConfig` first, and that DECODES the config (`strictDecodeProblem` and kind
   overrides such as AggregateStep.scala:182-187), so a check appended after it runs too late. State that the name
   check runs first in `rawConfigProblem`, or that D3's TreeMap decode plus D4 guarantee no hashed collection of
   names is built inside any `validateRawConfig`. Either way D2's "before any hashed collection is built" becomes a
   checkable statement. State which policy RestorePriorStored takes (it must not refuse).

4. **D5 misses two request sites.**
   - (a) **Draft-preview step configs.** `POST draft-preview` carries up to 50 steps with arbitrary configs.
     DraftPreviewStepDecoder.scala:17-30 decodes them through `stepRepo.domainOf`, the tolerant read path, and never
     calls `rawConfigProblem`. They are then RUN against up to 10,000-row frames in a 4 MiB body. A rename with
     16,000 same-hash targets there is refused by nothing in D2, because draft preview is not one of D2's "step-config
     write" routes.
   - (b) **Static dataset create.** `DataSourceService.validateStatic`/`createStatic` (DataSourceService.scala:176,264-295)
     takes caller `columns` names that become row keys, and the proposal dry run uses the same function. D5 lists only
     `PUT /api/data-sources/:id/schema`. HEL-2212 refuses such a dataset only at run time (EnginePreReadOps.scala:80),
     after it has been stored.

   Add both to D5, D2 and tasks 2.x, each with a boundary spec.

5. **D3's TreeMap changes behaviour for ordinary requests. D3's own claim, ticket AC4 and the spec's "Ordinary requests
   are unchanged" all require that it does not.** For more than 4 entries, today's decoded map iterates in HashMap
   order. A TreeMap iterates in sorted order. Not every consumer is order-independent:
   - `RenameStep.apply` (RenameStep.scala:61-67) is a sequential `foldLeft`. Chained or swapped renames
     (`a->b, b->c`, or `a->b, b->a`) with 5 or more entries give different rows depending on iteration order.
   - The ephemeral REST path sends headers in map order (RestRequestComposer.scala:191).

   Either build a TreeMap only when `tooManySameHash(keys)` is true and keep today's construction otherwise, so
   ordinary maps stay byte- and order-identical, or show that every consumer is order-independent and fix or record
   RenameStep. Add a regression spec: a rename with 5 or more entries that contains a chain must give the same output
   before and after the change.

6. **Plan red-first probes for D3 and for the CR4 sites.** Task 5.2 mutates "each TreeMap decode", but no task 1.2/1.3
   probe exercises a STORED config holding more than 8 same-hash names. Such a config can only exist when it is
   written past the new check (direct repository or DB insert), and then GET, analyze, run or a draft undo decodes it.
   Without that probe the mutation cannot turn anything red. Add it to task 1.2 (red: CPU on main; green: decode in
   milliseconds, no refusal). Also add draft-preview step-config and static-dataset-create probes for CR4.

### Non-blocking notes

- D2's example "a filter's `in` values" does not exist. FilterCondition has a single `value: Option[String]`
  (FilterStep.scala:15). Drop or replace the example.
- Precedent worth citing: connector headers are already capped at 20 (`ConnectorHeaders.MaxHeaders`). A count cap on a
  source's REST `headers` would be a simpler second bound, but this is optional.
- The planner notes cite premise-validation.md. It lives in `.concertino/runs/HEL-2221/evidence/`, not in the change
  dir, so say that in design.md.
- D4 note: `SelectStep.scala:51` `cfg.fields.toSet` is an immutable set and is safe only after the D2 check, as D4
  says. That holds only if CR3's ordering is fixed.
