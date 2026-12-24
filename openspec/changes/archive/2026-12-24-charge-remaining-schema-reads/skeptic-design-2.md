## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 4d3988e12b438b0486e7216ebd26f565c5e656e9 (change dir untracked). Paths are under `backend/src/main/scala/com/helio/`.
No server, DB or test run: findings come from reading the code and from arithmetic. Heap figures marked "estimate" were not measured.

### What I verified (with evidence)

- `scripts/concertino/prior-reports.sh ... skeptic-design` answered `READY count=1`; I read skeptic-design-1.md in full.
- `openspec validate charge-remaining-schema-reads --strict`: valid. A word diff of the MODIFIED requirement against
  `openspec/specs/source-read-limits/spec.md` shows only the intended edits; no scenario was lost.
- `.inferredSchema` and `inferred_schema` readers in `backend/src/main/scala` match the design's direct-use list. All
  `DataSourceResponse.fromDomain` callers fall under D1's signature change, so an emptied list there is a compile error.
- D3 arithmetic: `heldBytes(20,000, 640,000)` = 8.11 MiB, and 200 sources x 100 columns x 32 characters is exactly at the limit. Correct.
- D7 arithmetic: `heldBytes + saveBytes` for Sleeper = 327.6 MiB, under 352. Correct.
- D4 arithmetic: `heldBytes` for Sleeper = 156.1 MiB (154.4 for the synthetic 16-character names). Two such claims are 312.2 MiB, which FITS
  the 352 MiB pool (change request 1).
- `AnalyzeStepResponse` carries `inputSchema` AND `outputSchema` per step (`PipelineServiceSupport.scala:89-91`), beside one list per root.
- `schemaHold` closes the unit once a strict response is built (`api/routes/SchemaHold.scala`), as D4 says.
- Callers of `analyze` and `schemaAtNode`: three groups are missing from, or misclassified by, D4 (change requests 2 and 3).
- Every writer of `inferred_schema` I found also writes `updated_at`, so D5's version check is sound.

### Stated selection criterion

"no uncharged whole-list parse left, by construction; concurrent wide reads never exhaust the heap; no refusal for an
ordinary workspace because the pool is full." (design.md, Goals)

### Prior change requests

- skeptic-design-1.md #1: "**D1 silently empties the refresh response of CSV, text, PDF and image sources, and D8 would not catch it.**"
  - "Add this path to D1 or D6, to tasks 2.x and to the byte-identity specs in 3.4. ... Say whether that is preserved ... A wide CSV answered with
    the previous list also needs a charge." — RESOLVED (D6 first bullet: previous list kept, read and claimed before the write; tasks 2.7, 3.4; spec
    scenario "A file source is refreshed").
  - "Fix the guard. ... make the difference visible to the compiler ... `inventory.md` must list every `fromDomain` caller" — RESOLVED
    (D1 `fromDomain(ds, columns)`; D8).
- skeptic-design-1.md #2: "**D4/D9: the analyze claim ends before the memory it admits is gone, and the heap proof has no pass condition.**"
  - "Either hold the analyze claim (sized for it) until the response is marshalled or written. ... Or state plainly that concurrent wide analyzes can
    still run out of memory, and raise that as an escalation before execution." — UNRESOLVED. The claim is now held until marshalling, but it is not
    sized for what it admits, and the stated reason that this is enough ("wide analyzes are serialised by the pool") is false. See change request 1.
  - "In both cases write the pass condition for the 3-concurrent-analyze run into task 3.2" — RESOLVED (D9, task 3.2), subject to change request 1.
- skeptic-design-1.md #3: "**D5 takes a claim, a per-user slot and a possible 503 for ordinary source pages.** ... Set a rule that keeps ordinary pages
  unclaimed ..., give its worst-case uncharged memory under concurrency, and add a spec: full pool plus 200 ordinary sources gives 200. Check the
  same sum-over-everything floor for context-analyze" — RESOLVED (D3 floor and worst case; D4 context-analyze still answers the pipelines within the floor;
  spec scenario "An ordinary page on a full pool"; task 3.1).
- skeptic-design-1.md #4: "**D5: the charge covers one batch, but the design allows two.** ... Either drop the prefetch or charge two batches, and make
  design and spec agree." — RESOLVED (D5 "No prefetch"; spec "one batch in memory at a time").
- skeptic-design-1.md #5: "**D5: a batch read is not bounded against change, except for split sources.**"
  - "State the bound for every batch." — RESOLVED ("stops past the bucket's counts").
  - "Say what `updated_at` is compared with ..., and what a source deleted mid-stream does." — RESOLVED (the precount's `updated_at`; deletion fails the stream).
  - "An unsplit source rewritten after the page read would pair the old name and `updatedAt` with the new list. ... Decide and state it." — RESOLVED
    (each list row carries `updated_at`; reads repeat, then busy).
  - "Say what a badly shaped stored list does on this route" — RESOLVED (read whole before the response starts, fails as today).
- skeptic-design-1.md #6: "**D6: no outcome is given when the previous list cannot be charged after the config was already saved.** ... Name all
  three sites, choose the behaviour ..., and add a spec." — RESOLVED (D6 third bullet names the sites and chooses a 503 that says the edit was saved;
  spec requirement text; task 3.1). See the note on `CreateSourceEnvelope:129`.
- skeptic-design-1.md #7: "**Missing spec delta.** ... Add a MODIFIED delta for that requirement and list it in the proposal." — RESOLVED (MODIFIED
  requirement present and listed in the proposal; diffed against the base spec).

### Criterion drift

Old: "no uncharged whole-list parse left, by construction; no availability loss for ordinary workspaces." New: the same two parts, the second
narrowed to refusals caused by a full pool, plus "concurrent wide reads never exhaust the heap". Ruling: `refinement`. It is stricter on the
ticket's own symptom, and every prior argument still applies under it. The design does not yet meet the added part (change request 1).

### Verdict: REFUTE

### Change Requests

1. **D4/D9: wide analyzes are not serialised by the pool, so the heap goal and the spec scenario are not met by this design.**
   D4 says "Effect: wide analyzes are serialised by the pool" and uses that to leave the body unpriced. But D4's own baseline rule makes the
   usual analyze (no baseline yet, or one equal to the primary list) claim ONE list: 156.1 MiB. Two claims are 312.2 MiB and fit in 352, so two
   bodies are built at once. A body holds one list per root and two per step.
   - Estimate, synthetic Sleeper list, per list in the body: about 18 MiB of response objects, 69-95 MiB of JSON tree (HEL-2215 measured 138.2 for the
     four-member element; analyze's has two), 28 MiB of String and 28 MiB of bytes. A two-step pipeline has 5 lists, about 0.8-1.0 GiB per request.
     Two at once plus the 256 MiB of other data is about 1.8-2.3 GiB, over the 1,536 MiB heap. A one-step pipeline lands near the limit.
   - D9 tests only the one-step case, so it can pass while the ordinary multi-step case still kills the backend. The Goal ("concurrent wide reads never
     exhaust the heap") and the scenario "Several wide analyzes at once" have no step limit, and Risks already admits that one analyze alone can
     exceed the heap.
   - context-analyze has the same hole. Its running estimate counts DISTINCT sources, so 20 pipelines over one Sleeper source cost one list in the
     estimate and at least 40 lists in the body.
   Required: choose one and make D4, D9, the Goal and the spec agree.
   - (a) Stream the lists out of the vectors already charged, with the existing writer (`SchemaShell` / `SchemaResponse`, HEL-2215 D4), generalised to
     `SchemaFieldResponse`. The tree, String and byte copies then disappear, the unit is held until the bytes are written, and the bodies stay
     byte-identical. Say how the per-step response objects are avoided or counted. The design does not mention this option, and it reuses existing machinery.
   - (b) Really serialise: a response-bearing read above the floor claims more than half the pool, and a stated rule covers bodies that exceed the heap alone.
   - (c) Keep the body unbounded, narrow the Goal and the scenarios to what is true, and raise that as an escalation BEFORE execution, not in the handback.
   In every case add to D9 a concurrent run with at least 2 steps, and a context-analyze run with several pipelines over one wide source.

2. **D4 does not cover the services that call `analyze` outside its route.** The hold is defined as "the routes use `schemaHold`", but these callers
   have no unit and no stated behaviour:
   - `WorkspaceContextService.assemble` (`:160`) runs `buildPipeline`, hence `pipelineService.analyze`, for EVERY pipeline at once with
     `Future.traverse` (`WorkspaceContextPipelineOps.scala:51`). It serves `WorkspaceRoutes:57`, `RefinementGrounding:88` and
     `DashboardAuthoringService:266`.
   - `WorkspaceSearchService.pipelineDetail` (`:262-263`, the assistant's `getResource`) analyzes the same pipeline twice.
   This is the worst fan-out on main: N whole parses at once for one request. With one claim per analyze, two would fit and the rest would be refused.
   The refusal is swallowed into `steps = []` plus `stepsError`, or into `None`, so the assistant silently loses the columns. With the 4 per-user slots
   it depends on how units are shared. The spec contradicts itself here: "workspace context and search, and assistant tools ... SHALL succeed whatever
   the list's width", although they do use the columns.
   Required: name these callers in Context and D4, and state who owns the unit, how many lists one request claims (for example the batched path of
   context-analyze, or a sequential walk that releases per pipeline, since only column names are kept), and what a wide pipeline shows when it
   does not fit. Fix the spec sentence, add tasks, a spec, and a D9 or 1.3 run of `assemble` with several pipelines over one wide source.

3. **D4 puts `schemaAtNode` in the wrong group, which makes some patch sets fail on an empty pool.** Its only caller is the patch-set Output-create
   resolver (`PatchSetOutputResolvers.scala:143`). The list is used for a check and discarded; it never goes into a response. Held on the
   request's `SchemaUnit`, where `openFor` on an open unit is "a plain `charge`", each Output edit adds another 156 MiB that is not a `schemaCharge`, so
   `releasingPhase` does not return it. A patch set creating three Outputs on one Sleeper-sized pipeline would always be refused busy, on an empty
   pool, and a retry never helps. Today it works, and it is the assistant's ordinary way to extend a pipeline (HEL-1639).
   Required: release its charge when each check ends (a phase sub-charge, or a `RowsHold` as for dry runs), or read each distinct source once per patch
   set. Add a spec: three Output creates over one Sleeper-sized root on an empty pool succeed.

### Non-blocking notes

- D6, `CreateSourceEnvelope:129`: "the inference charges are back" is not true today. `UnitSchemaCharge.around` keeps the held part
  (155 MiB on Sleeper) until the unit closes, and `fields` is still referenced there. Say that this branch releases the charge and drops the list first, or
  accept that both are held.
- D5, "Otherwise the remaining sources are wide" is not always so: 300 ordinary sources of 100 columns (a page allows 500) also cross the floor, take a
  claim, and need one bucket statement per remaining source. State this, or let one bucket span several small sources.
- D5: running the page transaction as REPEATABLE READ would give one snapshot for rows, precount and lists, and remove the 3-attempt retry and its 503
  for an ordinary page.
- D7: two Sleeper-sized source edits in one patch set are 655 MiB, more than the pool, but the second is refused "busy", which invites endless retries.
  Consider the too-wide refusal, or at least record it.
- The new 503 and 422 answers belong in `.claude/skills/helio-api-contract/SKILL.md` (its HEL-2215 bullet lists the covered routes). No task mentions it.
- `pipeline-context-analyze-read` allows an omitted item only when producing it "fails on the server". One line there about omission for width would keep the two
  specs in step.
- `workflow-state.md` is in the change directory; check that it is not committed by accident.
