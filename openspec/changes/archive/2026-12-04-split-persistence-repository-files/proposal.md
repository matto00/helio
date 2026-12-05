## Why

CONTRIBUTING.md caps a source file at ~400 lines. Six repository files under
`backend/src/main/scala/com/helio/infrastructure/persistence` are over it (5,556 lines, re-measured at af2a9bbea):
`pipelines/PipelineStepRepository.scala` 1545, `sources/DataSourceRepository.scala` 1418,
`pipelines/PipelineRunRepository.scala` 912, `pipelines/PipelineRepository.scala` 821,
`pipelines/OutputRepository.scala` 453, `pipelines/NodeSnapshotRepository.scala` 407. This is sub-wave 5a (HEL-1982)
of the backend main-file wave of the file-length cleanup backlog.

## What Changes

- Split each of the six files into cohesive files in the same package, each at or under ~400 lines, by moving whole
  members (methods, vals, nested types) verbatim. The repository classes keep their names, constructors and every
  public / `private[persistence]` / `private[pipelines]` / `private[sources]` member reachable on the same type with
  the same signature, so call sites and tests do not change (design D1-D3).
- Companion-object nested types (`*Row`, `*Table`, ADTs) keep their fully qualified names unless every importer is
  updated in this PR (design D3).
- Package `README.md` files and comment pointers that name a moved member's file are updated.
- Structure only: SQL text, Slick query shapes, DBIO composition, `.transactionally`, and which context/pool each
  query runs on (`ctx.withUserContext` / `ctx.withSystemContext` / `ctx.db` / snapshot variants) are unchanged.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. This is a production-code structural refactor with no behaviour change (`skip_specs: true`).

## Non-goals

- Any behaviour, query, migration, API, JSON or test change. A defect found while splitting becomes a follow-up triage
  escalation.
- Files of other wave-5 sub-waves and files a running lane (HEL-1961) edits.
- Test files, except import-only edits if a nested type's FQN changes (then they stay at or under 400 lines).

## Impact

Six production files in `com.helio.infrastructure.persistence.pipelines` and `...persistence.sources`, plus new
sibling files in those packages; package READMEs and comment pointers. No runtime, schema or wire change.
