## Why

CONTRIBUTING.md caps a source file at ~400 lines. Nine engine and service files under `backend/src/main` are over it
(5,063 lines, measured at af2a9bbea, which is still the base): `InProcessPipelineEngine` 1010, `PipelineProposalService`
711, `WorkspaceContextComputations` 538, `PipelineRunExecutor` 526, `WorkspaceContextService` 509, `PipelineService`
475, `DashboardAuthoringService` 471, `PipelineRunSucceededWrites` 422, `InsightRenderService` 401. This is sub-wave 5c
(HEL-1984) of the backend main-file cleanup; 5a (HEL-1982, PR #1371) established the proof method this change reuses.

## What Changes

- Split each of the nine files into cohesive files at or under ~400 lines in the same package. Class names,
  constructors, companion objects and every non-private signature stay where callers see them, so no call site outside
  the split files changes.
- Members move verbatim (byte-identical bodies and scaladoc) into package-private, self-typed mixin traits holding only
  `def`s, or into package-private helper objects for pure functions; every `val`/`lazy val`/`object` member of a class
  stays in its class in its original order. Top-level types defined beside a class (e.g. `StepExecutionException`,
  `SourceReadStats`, `NodeKey` next to the engine) may move to their own file in the same package (same FQN).
- Permitted non-move edits, each listed in evidence (design.md D1/D2 and C2 govern if this list and the design ever
  disagree): visibility widening of a `private` member to `private[pkg]`, and of the three `protected` members of
  `WorkspaceContextComputations` to `protected[workspace]`, only where a member is now referenced from another file;
  class-body import lines repeated verbatim at the top of a trait body; `extends` header edits mixing the new traits
  into a class, into `object PipelineService` and into `WorkspaceContextComputations` (the one exception to "traits
  hold only defs": the three join-hint constants move into `WorkspaceContextJoinHints`, which declares
  `this: WorkspaceContextComputations =>`, with `roundToFourDecimals` widened to `private[workspace]`); constructor params a trait needs become `private[pkg] val`;
  dead non-implicit imports pruned; comment/README/doc pointers updated; source-scanning guards (scripts or specs that
  read these files by path) re-pointed so they cover the same code, never weakened.
- Structure only: no change to evaluation order, Future composition, ExecutionContext choice, laziness or init order,
  SQL text, routes, JSON formats, log text, or prompt text sent to a model.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. This is a behaviour-preserving refactor of production code (`skip_specs: true`).

## Non-goals

- Any behaviour, bug or performance fix. A defect found while splitting becomes a follow-up triage escalation.
- Files of other sub-waves (5a persistence, 5b api/protocols/model, 5d services/sources) and every file in HEL-1961's
  diff (PR #1370), notably `PipelineProposalAnalyze.scala`, `SourceService.scala`, `SourceReadLimits.scala`,
  `RunLimits.scala`, `domain/connectors/*`, `DraftPreviewConfig.scala`.
- Test-code restructuring (test files change only if a source-scanning guard must be re-pointed); test suite names do
  not change, so `backend/project/test-suite-weights.tsv` is not touched.

## Impact

Production sources in `com.helio.domain.engine`, `com.helio.services.{pipelines,workspace,proposals,insights}`; any
guard script/spec that reads these files by path; comment and README pointers. No runtime, API, schema or migration
impact.
