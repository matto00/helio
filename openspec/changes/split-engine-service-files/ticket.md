# HEL-1984: Wave 5c: split backend main files over 400 lines in the pipeline engine and services

## Description

Sub-wave 5c of the wave-5 parent ticket of the file-length cleanup backlog (its id is deliberately not written in this
change: Linear's GitHub integration would close it on merge, and it is closed by the last sub-wave, 5d). Owner ruling
2026-12-04: four sub-waves by area, one PR each (5a persistence, 5b api/protocols/model, 5c engine/services, 5d
services/sources last).

Split the 9 engine and service files under `backend/src/main` that are over the ~400-line limit (5,063 lines at
af2a9bbea), with no behaviour change: InProcessPipelineEngine 1010, PipelineProposalService 711,
WorkspaceContextComputations 538, PipelineRunExecutor 526, WorkspaceContextService 509, PipelineService 475,
DashboardAuthoringService 471, PipelineRunSucceededWrites 422, InsightRenderService 401. The wave-5 parent's
acceptance criteria apply (below).

## Acceptance criteria

- Re-measure at start. Record the before and after line counts in the PR.
- Split each file into cohesive units with no behaviour change: routes, JSON formats and SQL stay the same. No public
  API, JSON shape or migration change.
- `sbt testFull` (run in shards) passes with the same test count, plus the Scala quality check, the schema-drift check
  and an e2e smoke.
- Every file this change creates or touches is at or under ~400 lines (test files touched only for imports included).

## Agent notes

- The file list is the 5c group in the wave-5 parent's run evidence (`pending-escalation.md`, main checkout).
- Can run in parallel with 5a (HEL-1982, PR #1371) and 5b (HEL-1983). Do not touch other sub-waves' files, nor the
  files in HEL-1961's diff (PR #1370), notably `services/pipelines/PipelineProposalAnalyze.scala`,
  `services/sources/SourceService.scala`, `domain/engine/SourceReadLimits.scala`, `domain/engine/RunLimits.scala`,
  `domain/connectors/*`, `services/pipelines/draftpreview/DraftPreviewConfig.scala`.
- Refactor discipline: structure only. A bug found while splitting becomes a follow-up triage item, not a fix.
- Never write the parent epic's or the wave-5 parent's id in a PR title, body, branch or commit. The PR closes HEL-1984
  only.
