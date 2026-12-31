# Persistence — Pipelines

Pipeline, pipeline-step, pipeline-run, schedule, Output and node-snapshot persistence — the source->pipeline->Output chain's storage layer (HEL-904), plus `BinaryRefRepository` (the binary-ref index, keyed by pipeline_id/node_step_id).

Holds: `BinaryRefRepository`, `OutputRepository`, `NodeSnapshotRepository` (+ its package-private `NodeSnapshotFilterSql` SQL-fragment builders), `PipelineRepository`, `PipelineRunRepository`, `PipelineScheduleRepository`, `PipelineStepRepository`.

Each large repository keeps its class, constructor and companion in `<Name>Repository.scala` and mixes in self-typed, package-private `<Entity><Group>Ops` traits (same package, same `this`, so a test subclass override still intercepts every internal call): `NodeSnapshotOverwriteOps`, `OutputWriteOps`, `PipelineLookupOps` / `PipelineWriteOps` / `PipelineLastRunOps`, `PipelineRunInsertOps` / `PipelineRunCapOps` / `PipelineRunLiveOps` (HEL-2258: admission and retention of live runs) / `PipelineRunLifecycleOps` / `PipelineRunReadOps`, `PipelineScheduleClaimOps` (the scheduler's candidate read and the claim) / `PipelineScheduleWriteOps` / `PipelineScheduleLiveOps` (slow-down and watch stamps), `PipelineLiveFactsOps`, and `PipelineStepUpsertOps` / `PipelineStepWriteOps` / `PipelineStepSpliceOps` / `PipelineStepReorderOps` / `PipelineStepDeleteOps` / `PipelineStepTopologyOps`. Traits hold only defs; vals stay in the class.

Does NOT hold: repositories for other domains (this directory's tables only),
or business logic/validation (that belongs in `services/pipelines/`). The ACL
triad (`findById`/`findByIdOwned`/`findByIdInternal`, CONTRIBUTING.md)
applies here same as every other persistence subdirectory.
