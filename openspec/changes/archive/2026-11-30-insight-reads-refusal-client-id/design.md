## Context

`DraftDiff.planOutputs` resolves each draft Output to `(key, id, created)`: `key` is the `clientId` for a created
Output (with `id = newId()`) or the stored id. The kind/move refusals use `key`; `readsOk` builds
`s"Output '$id': $m"` with the minted `id`. `InsightReadsCheck.check` needs the minted id (`insightId`) to detect
self-reference, so only the message may change. Client: `knownNames` (draftSaveRequest.ts) maps draft steps, saved
steps, and created Outputs (`isDraftClientId`) to labels; `stepNamedBy` picks the earliest-named entity as the notice
subject; `PipelineDraftNotices` always prefixes it with "step".

## Goals / Non-Goals

**Goals:** the 400 names Outputs only by keys the client sent; the notice shows Output names, never ids the page
knows; an Output subject is not called a step.

**Non-Goals:** HEL-1894 (sentence terminator before "Your draft is still here." — this change does not touch that
string); patch-set or Output PATCH/create messages (they never mint an id in the request); restructuring
`DraftDiff.scala` (443 lines) — this change adds no lines to it; reads naming a created Output by client id (the
server refuses those as unknown today; unchanged).

## Decisions

### D1. Backend message uses the draft key
`readsOk` takes the draft key for the message and keeps passing the resolved id to `InsightReadsCheck.check`
(self-reference still detected on the minted id). The two call sites pass `key`. The offending ids listed after the
colon are the ids from the request's own `reads.outputs`, already client-sent. Net line change in `DraftDiff.scala`: 0.

### D2. Client names Outputs, existing and created
`knownNames` adds, after steps (steps keep precedence, as today): every draft Output (`ctx.draftOutputs`, created and
existing, draft name wins), then every saved Output (`ctx.outputs`, so an Output the draft deleted that a reads list
names still gets its saved name). `labelIdsIn` then replaces each Output id with its quoted name. Unknown ids stay.

### D3. Notice subject kind
`stepNamedBy` is generalised to return the subject's kind with its name: the `error` notice carries
`subject: {kind: "step" | "output", name} | null` instead of `stepName`. `PipelineDraftNotices` renders
`Couldn't save step "<name>": ` for a step and `Couldn't save Output "<name>": ` for an Output. Rationale: the AC asks
the notice to show the Output's name; with D2 an existing Output becomes nameable, and calling it a "step" would be a
false statement in the UI. Alternative rejected: keep `stepName` and exclude Outputs from the prefix (inconsistent with
HEL-1733 D9, which already names created Outputs in the prefix). The `Output` capitalisation matches existing UI copy
("An Output"). This supersedes the HEL-1542 sentence in the living `pipeline-draft-mode-ui` requirement "A refused save
names steps by label" ("The notice's 'Couldn't save step' prefix SHALL name the step or Output the message names
first"); the delta MODIFIES that requirement rather than adding a contradicting one.

### D4. Live trigger path for the visual check
No draft UI lets an insight read another insight (the reads checklist offers saved non-insight Outputs only,
`ui/outputEditor/useInsightEditorState.ts`), so "reads another insight" is jest/backend-only. A real UI path exists for
both subjects, because the draft `outputDelete` op never prunes an insight's `config.reads` and `planOutputs` builds
`kept` from surviving Outputs only: on a pipeline with at least two saved non-insight Outputs (no panel bound to the
one deleted), (a) created subject: in one draft add an insight Output whose reads include saved Output X, then delete
X, Save & run; (b) existing subject: save an insight Output first (reads not including X), then in a new draft change
its reads to include X and delete X, Save & run (reads must change, per the tolerance rule). Expected notice:
`Couldn't save Output "<insight>": Output "<insight>": reads.outputs must name ...: "<X name>"` with no id. If a live
path fails, report it; a mocked or intercepted response is not acceptable as the running-app evidence.

## Risks / Trade-offs

- An Output id equal to a step id would label as the step: ids are UUIDs or `draft-` client ids; steps keep precedence
  as today.
- Renaming `stepName` touches every reader of the `error` notice; the executor must grep all of them.

## Gate-Chain Implications Checklist

Not applicable: no `.husky/**` file or script the pre-commit hook invokes is changed.
