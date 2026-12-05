# HEL-1982: Wave 5a: split backend main files over 400 lines in persistence (repositories)

## Description

Sub-wave 5a of the file-length cleanup backlog's wave 5 (backend main files). Owner ruling 2026-12-04: four
sub-waves by area, one PR each (5a persistence, 5b api/protocols/model, 5c engine/services, 5d services/sources last).

Split the 6 repository files under `backend/src/main` that are over the ~400-line limit (5,556 lines at af2a9bbea),
with no behaviour change: PipelineStepRepository 1545, DataSourceRepository 1418, PipelineRunRepository 912,
PipelineRepository 821, OutputRepository 453, NodeSnapshotRepository 407. The wave's acceptance criteria apply. SQL
text and Slick queries stay identical.

Agent notes: the file list is the 5a group in the parent epic's run evidence (pending-escalation.md). Re-measure at
the start. Can run in parallel with 5b and 5c. Never write the parent epic's id in a PR title, body, branch or commit;
name the branch with this ticket's id.

## Acceptance Criteria

- Each of the six files is at or under ~400 lines, and every file this PR creates or grows is at or under ~400 lines.
- Structure only: routes, JSON formats, SQL text, Slick query shapes, transaction boundaries (DBIO composition,
  `.transactionally`), the pool/session context each query runs on (app pool via user context vs the RLS-bypassing
  privileged/system pool), migrations and public signatures are identical in effect.
- Call sites do not change, or every importer is updated in the same PR.
- Proof: `sbt testFull` in shards before and after with the same test count, names and outcomes; Scala quality check;
  schema-drift check; an e2e smoke.
- A defect found while splitting becomes a follow-up triage item, not a fix.
- The PR closes HEL-1982 only; it never names the parent epic.

## Driver constraints (binding, restated)

Out of scope / do not touch: files of other sub-waves (5b/5c/5d) and HEL-1961's files
(services/sources/SourceService.scala, domain/connectors/*, domain/engine/SourceReadLimits and RunLimits,
services/pipelines/PipelineProposalAnalyze, draftpreview/DraftPreviewConfig). If another lane edits
`backend/project/test-suite-weights.tsv`, keep both sets of rows. Merge from main before the final gate.
