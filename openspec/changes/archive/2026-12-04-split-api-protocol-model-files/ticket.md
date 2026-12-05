# HEL-1983: Wave 5b: split backend main files over 400 lines in api routes, JSON protocols and the domain model

## Description

Sub-wave 5b of the file-length cleanup backlog's wave 5 (backend main files). Owner ruling 2026-12-04: four
sub-waves by area, one PR each (5a persistence, 5b api/protocols/model, 5c engine/services, 5d services/sources).

Split the 8 files under `backend/src/main` that are over the ~400-line limit in the api, protocol and domain-model
area (5,216 lines at af2a9bbea), with no behaviour change: ApiRoutes 1198, model.scala 918,
AssistantProposalToolSchemas 655, DataSourceProtocol 653, PipelineAnalyzeProtocol 459, PipelineStepProtocol 458,
PipelineProtocol 451, PipelineStep.scala 424. The wave-5 parent's acceptance criteria apply.

This sub-wave carries the spray-json risk: moving an implicit format can silently change which format is picked.
Routes and JSON shapes stay identical, proven by the seam fixtures and the full suite.

Agent notes: the file list is the 5b group in the wave-5 pending-escalation evidence (main
checkout). Re-measure at the start. Can run in parallel with 5a and 5c. Never write the parent epic's id in a PR
title, body, branch or commit; name the branch with this ticket's id.

## Files (re-measured at af2a9bbea, identical to the ticket)

| File | Lines |
|---|---|
| `backend/src/main/scala/com/helio/api/ApiRoutes.scala` | 1198 |
| `backend/src/main/scala/com/helio/domain/model/model.scala` | 918 |
| `backend/src/main/scala/com/helio/api/protocols/assistant/AssistantProposalToolSchemas.scala` | 655 |
| `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceProtocol.scala` | 653 |
| `backend/src/main/scala/com/helio/api/protocols/pipelines/PipelineAnalyzeProtocol.scala` | 459 |
| `backend/src/main/scala/com/helio/api/protocols/pipelines/PipelineStepProtocol.scala` | 458 |
| `backend/src/main/scala/com/helio/api/protocols/pipelines/PipelineProtocol.scala` | 451 |
| `backend/src/main/scala/com/helio/domain/model/PipelineStep.scala` | 424 |

## Acceptance Criteria

- Each of the eight files, and every file this change creates, is at or under ~400 lines.
- No behaviour change: routes (and their concatenation order), JSON formats and shapes, SQL text, Slick queries,
  migrations, logger names and public signatures stay identical; call sites keep compiling unchanged or every
  importer is updated in the same PR.
- `AssistantProposalToolSchemas` text sent to the model is byte-identical.
- Proof: `sbt testFull` in shards before and after with the same test count, names and outcomes; Scala quality
  check; schema-drift check; seam fixtures; an e2e smoke.
- Any test file touched only for imports stays at or under 400 lines.
- A bug found while splitting becomes a follow-up triage item, not a fix.
- The PR closes HEL-1983 only and never writes the parent epic's id.

## Out of scope

Files of other sub-waves (5a persistence, 5c engine/services, 5d services/sources); the files HEL-1961 edits
(`services/sources/SourceService.scala`, `domain/connectors/*`, `domain/engine/SourceReadLimits`/`RunLimits`,
`services/pipelines/PipelineProposalAnalyze`, `draftpreview/DraftPreviewConfig`).
