## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 4d3988e12b438b0486e7216ebd26f565c5e656e9 (change dir untracked). Paths are under `backend/src/main/scala/com/helio/`.
No server, DB or test run: findings come from reading the code and from arithmetic on the repo's constants. Figures marked "estimate" were not measured.

### What I verified (with evidence)

- `prior-reports.sh ... skeptic-design` answered `READY count=2`; I read both reports in full.
- `openspec validate charge-remaining-schema-reads --strict`: valid.
- D4 streaming is feasible on the existing machinery. `SchemaShell.arrays` / `SchemaJsonStream` write lists element by element behind once-checked
  markers, and `toAnalyzeStepResponse` (`PipelineServiceSupport.scala`) only maps the two schemas, so emptying them leaves the shell equal.
- D4 sharing claim: `filter|limit|sort|dedupe|upsertsource`, `fillnull` and disabled steps return the input vector itself. `rename` and `cast` make a new
  object per column; `compute`, `window`, `datebucket` and `stringops` make a new vector (`ColumnSchemaInference.scala`, `ReshapeSchemaInference.scala`).
- Arithmetic (Sleeper, 656,710 columns, 10,721,855 characters): one list 156.1 MiB; list plus a different baseline 311.2; one derived vector at 48 bytes per
  column 30.1; D7's `heldBytes + saveBytes` 327.6; pool 352.
- Three concurrent analyzes with an equal baseline and one rename: two claims (312.2), the first derived charge fits (342.2), the second is refused. At least one 200, as
  D9 says.
- `SchemaUnit.charge` answers too wide only when ONE charge exceeds the capacity; a sum that exceeds it is busy (`SchemaUnit.scala`).
- D5's REPEATABLE READ reason is right: `set_config` runs first in `withUserContext`.
- The remaining callers of `analyze` are the routes, `WorkspaceContextPipelineOps` and `WorkspaceSearchService`; D4 now names all of them.

### Stated selection criterion

"no uncharged whole-list parse left, by construction; concurrent wide reads never exhaust the heap; no refusal for an
ordinary workspace because the pool is full." (design.md, Goals)

### Prior change requests

skeptic-design-1.md
- #1 "**D1 silently empties the refresh response of CSV, text, PDF and image sources, and D8 would not catch it.**" (both arguments: the path, the guard)
  — RESOLVED (D6 first bullet; D1 `fromDomain(ds, columns)`; D8; tasks 2.7, 3.4).
- #2 "**D4/D9: the analyze claim ends before the memory it admits is gone, and the heap proof has no pass condition.**"
  - "Either hold the analyze claim (sized for it) until the response is marshalled or written." — RESOLVED for analyze (D4 streams the lists from the charged vectors
    and holds the unit until the bytes are written). The same defect remains for `assemble`: change request 3.
  - "In both cases write the pass condition for the 3-concurrent-analyze run into task 3.2" — RESOLVED (D9, task 3.2).
- #3 "**D5 takes a claim, a per-user slot and a possible 503 for ordinary source pages.**" (rule, worst case, spec, context-analyze) — RESOLVED (D3, D4, spec, task 3.1).
- #4 "**D5: the charge covers one batch, but the design allows two.**" — RESOLVED (D5 "No prefetch").
- #5 "**D5: a batch read is not bounded against change, except for split sources.**" (bound, comparison, deletion, mixed row, bad shape) — RESOLVED (D5 bullets 1, 3, 4).
- #6 "**D6: no outcome is given when the previous list cannot be charged after the config was already saved.**" — RESOLVED (D6 third bullet).
- #7 "**Missing spec delta.**" — RESOLVED (MODIFIED requirement present).

skeptic-design-2.md
- #1 "**D4/D9: wide analyzes are not serialised by the pool, so the heap goal and the spec scenario are not met by this design.**"
  - "choose one and make D4, D9, the Goal and the spec agree" — RESOLVED: option (a) chosen. The drift arrays were left out of it: change request 2.
  - "Say how the per-step response objects are avoided or counted." — RESOLVED (D4: written from `Vector[SchemaField]`; derived vectors charged).
  - "add to D9 a concurrent run with at least 2 steps, and a context-analyze run with several pipelines over one wide source" — RESOLVED (D9 bullets 2, 3).
- #2 "**D4 does not cover the services that call `analyze` outside its route.**" — RESOLVED: callers named, one claim per request, visible `stepsError`, spec
  sentence split, tasks 2.5 and 1.3, D9 run. What happens after the claim is released is change request 3.
- #3 "**D4 puts `schemaAtNode` in the wrong group, which makes some patch sets fail on an empty pool.**" — RESOLVED (own `RowsHold` per check; spec scenario; task 3.1).
  The combination with D7 is new: change request 4.

### Criterion drift

Unchanged from round 2.

### Verdict: REFUTE

The structure is sound and I would not reopen it. The four points below are narrow edits to D4, D7, D9, the spec and tasks.

### Change Requests

1. **D4: a Sleeper-sized analyze is refused on an EMPTY pool as soon as the source has drifted and two steps derive a list.**
   When the baseline differs, D4 counts it in the same claim and holds it on the unit: 311.2 MiB. Each derived vector then charges 30.1 MiB. Two such steps (a
   `rename` and a `compute`, say) need 371.3 MiB, above 352. The answer is the busy 503, on an empty pool, on every retry, until the pipeline runs again.
   A baseline differs after any refresh that changed a column, which for Sleeper's player list is the normal state between a refresh and the next run. This breaks C1
   ("Stop and report if ... a Sleeper-sized analyze ... is refused on an empty pool") and the scenario "A Sleeper-sized analyze on an empty pool". D9 would not show
   it: its runs do not name a drifted baseline.
   Required: the baseline is needed only for the diff. Take the diff first, drop the baseline and give its share back (`SchemaUnit.phase` exists), and only then charge
   derived vectors; or compute the drift in SQL. Add to D9 and 3.1: a drifted baseline, two or more deriving steps, one analyze on an empty pool is 200.

2. **D4: the drift arrays are still built as a JSON tree.**
   The response also carries `sourceSchemaDrift.addedColumns`, `removedColumns` and `typeChangedColumns` (`PipelineAnalyzeProtocol.scala:26-30`). D4's list of
   streamed arrays leaves them out, so they stay in the shell: tree, String and bytes. After a config edit from a narrow reply to a Sleeper-sized one, `addedColumns` has about
   656,000 entries. The claim then covers one list (156 MiB), so two such requests are admitted, each with a fourth uncharged list and its copies (estimate: 150-170 MiB each).
   `PipelineSchemaDrift.diff` also builds two name maps and their key sets of that size, uncharged. It contradicts the spec ("without holding a JSON copy, a text copy or a byte
   copy of any list").
   Required: stream the three drift arrays too (the generalised element writer covers `TypeChangedColumnResponse`), charge the drift vectors, skip the diff when the
   baseline is equal, and add one wide-drift case to 3.2 and 3.4.

3. **D4/D9: `assemble` (and the assistant's pipeline detail) release the claim before their large allocation, so the Goal is false for them.**
   The claim ends once the steps are column names. After that `WorkspaceContextBudget.apply` calls `coreSize`, which builds `response.toJson` and one `compactPrint` String of the WHOLE
   response, and the route then builds the tree, String and bytes again. Steps are never shed ("tier 0"). For D9's own case (5 pipelines, 2 steps, 656,710 names each) that is 6.6 million
   `JsString`s and a String of about 125 MB; estimate 400-500 MiB per request, with nothing charged. Because the claim is already back in the pool, the pool no longer limits how many
   requests are in this state: two or three workspace-context calls at once can exhaust the 1,536 MiB heap.
   Risks says only "strings of the one shared list", which leaves the tree and the String out, and D9 runs one request alone. `pipelineDetail` has the same shape
   (`AssistantToolExecutor.scala:164-168`, `detail.toJson.compactPrint` after the claim is closed), and Risks says D9 measures it, but D9 has no such run.
   Required, one of:
   - keep a claim that covers the names and their JSON until the response is written (the unit, or a charge sized from the name count), degrading pipelines that do not fit; or
   - degrade to `stepsError` any pipeline whose step columns exceed a fixed bound (the whole context has a 200,000-character budget, so such a list has no reader), and change the spec
     sentence "Each pipeline's `steps` SHALL equal those it had before" and the "Pipelines over one very wide source" scenario to match; or
   - narrow the Goal, record the hole in the non-goals and raise it as an escalation before execution.
   For either fix add a D9 run of 3 concurrent `assemble` calls and one of the assistant's pipeline detail, each with a pass condition.

4. **D7: a patch set that edits a wide source and also checks an Output on it always fails, and is told to retry.**
   A Sleeper-sized rename holds 327.6 MiB until the patch-set request ends. A later edit in the same set that reads the same source's list (`schemaAtNode` for an Output create, or
   `StoredSchemaLists` for a pipeline create with Outputs) needs another 156.1 MiB without waiting, and gets the busy 503 on an empty pool, every time. In the other order the
   Output check passes, because its hold is already closed, so the outcome depends on edit order. D7 and the spec cover only two source edits.
   Required: reuse the list the request already holds for that source, or refuse as too wide when the request's own charges plus the new one exceed the capacity. State the rule, and
   add one spec for a source rename followed by an Output create over the same wide source. The own-charges rule should apply to every `SchemaUnit` charge in this change, so
   that a derived-vector charge that can never fit (seven or more deriving steps on Sleeper: 366.5 MiB) is not called busy either.

### Non-blocking notes

- D9's runs use a rename. `compute` also builds a name set and a type map of the whole list before the derived charge is taken, and a `join` with a wide secondary makes new `right_`
  names, which 48 bytes per column may not cover. Include both shapes when 1.3 fits the figure.
- `SchemaJsonStream.contentLength` is a full pass, run before the response starts and inside the 20 s request timeout. A 5-step Sleeper analyze has 11 lists, about 7.2 million
  elements, but at most a few distinct vectors. Counting each distinct vector once removes most of it. Record the time in 3.2.
- The same analyze is about 300 MB of JSON, so the new 60 s send deadline needs about 40 Mbit/s. Risks lists the deadline for the sources list only; add the analyze routes.
- D4 does not say whether `assemble` gives each pipeline's derived vectors back before the next one. If they add up, five pipelines with two deriving steps each do not fit (156 + 300 MiB),
  and the scenario's "every pipeline lists its steps' columns" fails. State the steps the scenario assumes, or reduce pipeline by pipeline. For `context-analyze` the lists must stay, so its scenario
  "all five items are present" needs the same qualifier.
- `workflow-state.md` is still in the change directory; check that it is not committed by accident.
