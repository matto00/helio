## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed tree: HEAD `ac03389b59d5b7e19b02416202b9cbdd35f46955` (main tip; the change dir is untracked planning artifacts).

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/draft-save-insight-reads-client-id/HEL-1895`.
- **Root cause / D1 is correct.** `DraftDiff.scala:369` resolves a created Output to `(cid, newId(), true)`; `readsOk`
  (`:385-387`) formats `s"Output '$id': $m"` with the minted `id`, while the kind/move refusals at `:393-395` use `key`.
  `InsightReadsCheck.check` (`domain/outputs/InsightReadsCheck.scala`) needs `insightId` only for the self-reference
  test, and its offending list is `cfg.reads.outputs` (ids the request sent). So changing only the message to `key` is
  the whole backend fix. Zero net lines is feasible: change the `readsOk` signature/message line and add an argument at
  the two call sites (`:397`, `:398`). `scripts/check-scala-quality.mjs` has no hard line-length rule that would force a
  reflow. File is 443 lines today (`wc -l`). No other draft-save path checks reads (`grep reads` in `DraftSaveService`/
  `DraftSaveTransaction`: only `DraftDefinitionReads`).
- **D2 coverage (question 2).** Ids the message can contain: the subject key (created clientId after D1, or an existing
  stored id) and the request's `reads.outputs`. In the UI the reads checklist offers only saved, non-insight,
  non-draft Outputs (`ui/outputEditor/useInsightEditorState.ts:25-30`), so a reads id is either an existing Output still
  in the draft (covered by `ctx.draftOutputs`) or one the draft deleted (covered by `ctx.outputs` = `allOutputsRef`,
  the pipeline's saved Outputs, `usePipelineDraftSave.ts:183-189`). Created clientIds are already mapped
  (`knownNames`, `draftSaveRequest.ts:62-71`). Anything else (another pipeline's id, a hand-crafted id) is unknown and
  stays verbatim, which the spec permits. Coverage is complete for every id the page can know.
- **D3 justification (question 1).** After D1 alone, the existing client code already maps a created Output's clientId
  to its name and `stepNamedBy` returns it, so the notice would read `Couldn't save step "Weekly summary"` for an
  Output: a false statement in the UI introduced by fixing the bug. D2 widens this to existing Outputs. Correcting the
  noun is in-scope for AC2 ("the client notice shows the Output's name") and comparable to copy choices HEL-1542
  self-approved; I do not judge it an owner-level product question. Readers of `stepName` are few and enumerable
  (`usePipelineDraftSave.ts:131,155,246`, `draftSaveRequest.ts:225`, `PipelineDraftNotices.tsx:44-45`, plus tests).
  The repeated name in prefix + message matches the accepted HEL-1542 D3 pattern. BUT see CR1: the change contradicts
  a live spec requirement that the deltas do not modify.
- **HEL-1894 not widened (question 5).** D3 touches only the prefix; `{notice.message} Your draft is still here.`
  (`PipelineDraftNotices.tsx:46`) stays. Non-Goals state it explicitly.
- **Visual reachability (question 3).** No draft UI lets an insight read another insight (candidates exclude
  `kind === "insight"`), so spec scenario "existing insight reads another insight" is jest/backend-only. A real path
  exists for both subjects: the draft `outputDelete` op (`state/draftOps.ts:39`, `usePipelineDraft.ts:302-313`) does
  not prune any insight's `config.reads` (no `reads` handling in `draftOps.ts`/`pipelineDraft.ts`/`usePipelineDraft*.ts`),
  and `planOutputs` (`:383`) builds `kept` from survivors only, so reading saved Output X and deleting X in the same
  draft makes X unknown. The 400 is raised in `DraftDiff` before any cascade 422. The plan (task 3.2) states none of
  this — see CR2.
- **AC3 red-on-main:** task 1.1(a) and 2.1(a)(b)(d) are genuinely red on main given the code above; mutations in 1.2/2.2
  target the right lines.
- **Spec deltas vs living specs:** `openspec/specs/pipeline-draft-mode-ui/spec.md:343-358` ("A refused save names
  steps by label") says: *"The notice's 'Couldn't save step' prefix SHALL name the step or Output the message names
  first"*. The new delta ADDs a requirement that an Output subject reads `Couldn't save Output "<name>": `.

### Verdict: REFUTE

### Change Requests

1. **Spec contradiction — convert the UI delta to a MODIFIED requirement.** `specs/pipeline-draft-mode-ui/spec.md`
   ADDs "A refused save names Outputs by name", but the living requirement "A refused save names steps by label"
   (`openspec/specs/pipeline-draft-mode-ui/spec.md:343-347`) mandates the `Couldn't save step` prefix for an Output
   subject. After archive both would stand and contradict each other. Write a `## MODIFIED Requirements` block for
   "A refused save names steps by label" (full replacement text, its existing scenarios kept) whose prefix sentence
   says the prefix is `Couldn't save step "<label>": ` for a step subject and `Couldn't save Output "<name>": ` for an
   Output subject; fold the Output-naming rule and scenarios into it (or keep the ADDED one but scoped so nothing in
   it restates the prefix). Update design.md D3 to cite that it supersedes the HEL-1542 spec sentence.
2. **State the live trigger path in task 3.2 (and design Risks).** Required visual evidence must not depend on the
   executor discovering a path, and "reads another insight" is not producible in the UI. Specify: pipeline with at
   least two saved non-insight Outputs (no panels bound to the one deleted); (a) created subject: in a draft, add an
   insight Output whose reads include saved Output X, then delete X in the same draft, Save & run; (b) existing
   subject: save an insight Output first, then in a new draft change its reads to include X and delete X, Save & run
   (reads must change, per the tolerance rule). Expected notice: `Couldn't save Output "<insight>": Output "<insight>":
   reads.outputs must name ...: "<X name>"` with no id. State the fallback explicitly: if a live path fails, report
   it rather than substituting a mocked/intercepted response as the "running app" evidence.

### Non-blocking notes

- Task 1.1(a)'s "no other Output id than the request's own" needs a concrete assertion: e.g. extract every UUID in the
  message and require the set to equal the request's reads ids (the minted id is not otherwise observable unless the
  spec reads it back — it can't, since nothing is written).
- D2 also feeds `stepNamedBy`; note the HEL-1542 case `outputs[$i]: nodeStepId '<sid>' ...` (subject Output by index,
  names a step) still yields kind `step` — a jest guard for it would protect the new kind logic.
- The insight-reads message ends with the id list and no period, so the notice reads `...: "X" Your draft is still
  here.` — that is HEL-1894's territory; do not fix here, but the screenshot will show it.
