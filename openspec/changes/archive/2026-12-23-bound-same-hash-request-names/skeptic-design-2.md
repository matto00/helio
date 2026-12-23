## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed tree: ed3de9e817d526f75b3065b17c3eec04ff837a70 (worktree HEAD; the change dir is untracked). Artifacts: ticket.md,
proposal.md, design.md, tasks.md, specs/request-name-limits/spec.md, skeptic-design-1.md, and the driver brief p2221.txt.

### What I verified (with evidence)

Round-1 change requests, checked against the artifacts and the code:

- **CR1 (string-valued names): addressed.** D2 now checks one union per config of every object key and every string leaf.
  That covers rename targets and aggregate `groupBy`/`alias`. Task 1.3 adds boundary specs for both.
- **CR3 (choke point): addressed in placement.** PipelineStep.scala:329-330 is
  `companionFor(kind)...validateRawConfig(raw).orElse(c.writeConfigProblem(raw))`. Putting the check first there runs it
  before any kind decoder. `StepConfigWritePolicy.RestorePriorStored` (StepConfigWritePolicy.scala:20) calls only
  `validateRawConfig`, so restores are not refused, and D2 states that. `raw` is a String. Every caller passes
  `config.compactPrint` of a spray-parsed JsValue (a TreeMap), so the walk builds no hashed map first.
- **CR4a/b (draft-preview step configs, static dataset create): addressed.** Both are in D2, D5 and tasks 2.3 and 2.5, and
  D8 has red probes for them. One detail: DraftPreviewStepDecoder.scala has no `bad()` helper. It builds
  `Left(ServiceError.BadRequest(...))` inline at :27-30. The outcome (400) is still right.
- **CR5 (order change): addressed.** D3 builds a TreeMap only when `tooManySameHash` is true and keeps today's
  construction otherwise. D8 and the spec add a chain-and-swap rename order regression.
- **CR6 (stored-config probe): addressed.** D8 and task 1.2 add a stored config written past the check, then read through
  GET, analyze, run and undo.
- **CR2 (error body): NOT correct. See CR1 below.** Round 1's own premise for CR2 was wrong, and the revision copied it.

New checks this round:

- Every `rawConfigProblem` / `StepConfigWritePolicy.problem` caller, and the status it returns (grep over
  backend/src/main/scala/com/helio/services):
  - PipelineStepWriteChecks.scala:53-54 (step create) returns `ServiceError.UnprocessableEntity(problem)`, which is **422**.
  - PipelineStepWriteChecks.scala:162-163 (step update, patch sets through the same checks) returns
    `UnprocessableEntity`, **422**.
  - PipelineCreatePreflight.scala:157-158 (transactional pipeline create) returns `UnprocessableEntity`, **422**. Its own
    doc comment at :141 says "strict `rawConfigProblem` (422)".
  - ProposalStructureOps.scala:160-161 (proposals) returns `UnprocessableEntity`, **422**. Its comment says
    "422 matches `pipeline-step-config-rejection`'s status".
  - PipelineStepWrites.scala:168-169 (duplicateStep, run **on the stored config**) returns `UnprocessableEntity`, **422**.
  - DraftStepConfigs.scala:50-51 (draft save) returns `bad()`, which is `ServiceError.BadRequest`, **400** (:15).
  - ServiceResponse.scala:144 maps `UnprocessableEntity` to 422 with a plain `ErrorResponse` body (:111 fallthrough).
    The 400s at PipelineStepWriteChecks:48-60 are the invalid-type and decode-failure branches. They are not the
    config-problem branch.
- Draft save has no step-count cap. DraftPreviewLimits.MaxSteps = 50 is applied only by DraftPreviewRequestDecoder:132.
  Draft-save client ids are hashed in DraftDiff.scala:93 (`clientIds ... .toMap`) and :163 (`all.groupBy(_._1)`, a
  Scala mutable hashed builder, the HEL-2212 D8a case). DraftSaveProtocol.scala:16,30,34 carry caller `clientId`s.
- D1's choice of refusal over a linear map, and the shared constant: still sound, as round 1 verified.
- EphemeralRestConfig (SourceConfigs.scala:123) is built from the same `RestApiConfigPayload.headers`
  (RestEphemeral.scala:24), so D3's helper format covers it. `QueryParams` is already a `Seq` of pairs (QueryParams.scala:18).

### Verdict: REFUTE

### Change Requests

1. **D7 and the spec give the wrong status for step-config refusals. As placed by D2, the check cannot produce the `400`
   that AC2 and the spec require.** D2 puts the check first in `PipelineStep.rawConfigProblem`. Every non-draft caller
   turns that result into `ServiceError.UnprocessableEntity`, a **422**: step create (PipelineStepWriteChecks:54), step
   update and patch sets (:163), pipeline create (PipelineCreatePreflight:158), proposals (ProposalStructureOps:161) and
   duplicate (PipelineStepWrites:169). Only draft save (DraftStepConfigs:51) and draft preview give 400. D7's statement
   "400 `ErrorResponse` via `ServiceError.BadRequest` ..., including step-config writes (PipelineStepWriteChecks:48-60,
   168)" is false: those 400 lines are the type and decode branches. Round 1's CR2 made the same mistake. Its correction
   about `StepConfigErrorResponse` stands, because the body is a plain `ErrorResponse`.

   Pick one option and make ticket.md AC2, design.md D7, the spec requirement ("SHALL be refused with `400`"), its
   rename scenario, the task 1.3 assertions and the task 4.1 contract line all agree with it:
   - (a) keep the placement and state the per-route status: 422 `ErrorResponse` on step create, update, patch-set,
     pipeline-create, proposal and duplicate writes, the routes' existing config-rejection status, and 400 on draft
     save, draft preview and the non-step families; or
   - (b) run the same-hash check as its own pre-step that returns `ServiceError.BadRequest` at each caller, and say
     where. The sentence "first in `rawConfigProblem`" then no longer describes the design.

   Option (a) is the smaller change and matches the spec's own "the error body that route already uses for its other
   validation errors". Whichever you pick, the boundary specs must assert the actual status per route.

2. **D2's ClientWrite caller list omits duplicateStep, and C1 contradicts what will happen there.**
   PipelineStepWrites.scala:168 runs `PipelineStep.rawConfigProblem` on the encoded STORED config. With the check placed
   first in `rawConfigProblem`, duplicating a legacy stored step that holds more than 8 same-hash names starts returning
   422. Today that duplicate succeeds. tasks.md C1 says the check runs "never in ... any stored read", and D3 says
   stored configs never start failing. State the intended behaviour and add it to D2's caller list:
   - refusing is consistent with HEL-1476 D1's "a legacy/invalid row cannot be copied past it", so it is a defensible
     choice; or
   - exempt duplicate.

   Either way, add one spec for it under task 1.3 or 5.3. The stored-config probe in task 1.2 needs it too.

3. **Draft-save client ids are left undecided.** D5's row D names DraftDiff. D6 and task 2.8 decide only draft preview
   (capped), proposals and pipeline create. Draft save has no step cap: `MaxSteps` 50 applies only to draft preview
   (DraftPreviewRequestDecoder:132). It hashes caller `clientId`s at DraftDiff.scala:93 (`toMap`) and :163 (`groupBy`,
   a mutable hashed builder that is slow even on bucket-sharing names, HEL-2212 D8a). Add draft save, its steps, roots
   and outputs `clientId`s, to D6 and task 2.8, with the D2 check (400 through `bad()`) and a D4 replacement for the
   `groupBy`. Or show a cap that bounds it. Add a red probe or boundary spec for it.

### Non-blocking notes

- D2: "refusing through the decoder's existing `bad()`" for DraftPreviewStepDecoder is inaccurate. That file has no
  `bad()`. It builds `ServiceError.BadRequest` inline (:27-30). For DraftPreviewRequestDecoder the claim is correct (:17).
- D3's Risks entry covers only per-row rename and cast on a legacy stored config. RestRequestComposer:135-143 rebuilds
  a hashed header map on every run of such a legacy source. That is the same accepted-residual class. Name it there
  too.
- D6 still reads as conditional ("Task 1.1 checks whether..."). Round 1 already found that no step-count cap exists for
  proposals or pipeline create. Write it as decided.
