## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD `af2a9bbeaa4202f63c9ce7df8748910acccf4d63` (the base; the change dir is untracked). Artifacts read:
ticket.md, proposal.md, design.md, tasks.md, skeptic-design-1.md. Spawn-cwd guard: `READY`.

### Round-1 change requests: addressed or not

1. **Import rule (CR1): addressed.** design.md D1 "Imports" lists all five class-body import sites and states rules
   (a) copy verbatim into the trait body, never hoist or add, (b) the imported-from param or `private val` becomes
   `private[pkg] val` and is listed, and (c) a new file's file-level imports are a subset of the base file's imports,
   with wildcard and implicit imports never removed. D5.1 makes the checker verify (a) and (c), and C2 repeats it.
   proposal.md's "Permitted non-move edits" list was not updated (see the notes below), but the design and the standing
   constraints are the operative text and they are unambiguous.
2. **`protected` members (CR2): addressed.** The design widens `contentFieldNames`, `overflowStructuredFieldNames` and
   `SampleColumnLimit` to `protected[workspace]` and records why it rejected the alternative (linearization). I
   checked the code: `grep protected` gives exactly those three (WorkspaceContextComputations.scala:47/99/105). Their
   only cross-file use is WorkspaceContextService.scala:417. The other eight files have no `protected` members (the
   one hit, InProcessPipelineEngine.scala:75, is a comment).
3. **`PipelineService` companion and logger (CR3): addressed with option (a).** The companion's `log` stays. Only
   `validateLaneReference`, `resolveRootTrunkAnchor` and `descendantStepIds` move, into a
   `PipelineServiceLaneChecks` trait that the companion mixes in. No new `getLogger` is allowed, and the design says
   the reference comparison must show that. I checked the code. All three helpers are `private[pipelines]`, and lines
   363-464 make no `log.` or `classify*` or `*Address` reference. The helpers are about 102 lines, which takes the
   file from 475 to about 373. `@tailrec` is on the local `walk` (about line 433), so trait finality does not matter.
4. **Constraint contradictions (CR4): addressed.** (a) C2 and D2 now spell out the single exception: the three
   join-hint constants move into `WorkspaceContextJoinHints`. They are trait-initialised fields that are not inlined,
   and the `$init$` comparison proves the move. (b) D4 keeps `extractBinaryRefs`/`isBinaryRefShape` in
   `PipelineRunSucceededWrites.scala`, so the 5a pointer (`PipelineStepRepository.scala:1178`) stays true. D6 says
   pointers in other sub-waves' or HEL-1961's files are recorded, never edited. Task 1.2 names that pointer.
   Round-1 non-blocking notes: `ExistenceNotLeakedRows` is now named in D6 and task 1.2, the
   `MdcPropagatingExecutionContext` call sites are listed in D2, and the scratch path in task 1.4 is exact. All three
   are taken up.

### Independent checks (new this round)

- **Companion private members reached from moved class members.** `PipelineProposalService` companion: `private val
  InlineSourceKinds` (about line 685). If a source-resolution trait uses it, it must be widened. The existing
  private -> `private[pkg]` rule covers that. The `InsightRenderService` companion has `private val ViewerRefusal` and
  `private final case class RenderContext`, but D4 moves only its top-level types, so the class body does not change.
- **Top-level types in the engine.** `sealed trait NodeKey` (96) and `RootKey`/`StepKey` (97-98) must share a file.
  Scala enforces this, and any D4 grouping ("one file, or one file per cohesive pair") can keep them together.
- **`WorkspaceContextJoinHints` as a parent trait.** The join-hint code (lines 408-538) calls `roundToFourDecimals`
  (`private def`, line 364, in the column-stats code that stays) and `normalizedNameTokens` (`private[services]`,
  line 131). A parent trait cannot see members of its child unless it declares `this: WorkspaceContextComputations =>`.
  `roundToFourDecimals` must then become `private[workspace]`, which the existing widening rule already permits. The
  design leaves the self-type implicit; it is an obvious compile-time fix (see the notes).
- **Line budgets.** InsightRenderService (401) goes to about 379 once lines 28-49 move. PipelineService goes to about
  373. The round-1 budgets for the other files still hold, since the base has not changed (HEAD is still `af2a9bbea`).
- **AC coverage.** Before/after counts are tasks 1.1 and 4.7 and C7. No behaviour change is D1-D5 plus the bytecode
  and verbatim proofs. Sharded testFull, the quality check, schema drift and the e2e smoke are tasks 4.3-4.6. Every
  touched file at or under 400 lines is C4 and task 4.7. Every AC has a task, and no task goes beyond the ticket.

### Verdict: CONFIRM

All four round-1 change requests are fixed in the design's substance, not just reworded. I found no remaining gap that
would leave an implementer guessing at a risk point, and none that would break a constraint.

### Non-blocking notes

- proposal.md is behind design.md. Its "Permitted non-move edits" list does not include the repeated class-body
  imports, the `protected` -> `protected[workspace]` widening or the `extends` header edits on `object
  PipelineService` and `WorkspaceContextComputations`. Its "traits holding only `def`s" line does not mention the
  join-hint constants exception. Sync it when convenient. Where the two disagree, design.md D1/D2 and C2 govern.
- In design.md D4 or D1, state that `WorkspaceContextJoinHints` declares `this: WorkspaceContextComputations =>`, and
  list the `roundToFourDecimals` widening ahead of time.

### Follow-up triage items

None.
