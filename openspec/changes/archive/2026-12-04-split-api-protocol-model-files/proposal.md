## Why

CONTRIBUTING.md caps a source file at ~400 lines. Eight Scala files under `backend/src/main` in the api routes, JSON
protocol and domain-model area are over it (5,216 lines at af2a9bbea). This is sub-wave 5b (HEL-1983) of the backend
main-file cleanup; 5a, 5c and 5d cover the other areas.

## What Changes

- `ApiRoutes.scala` (1198): the service wiring in the class body moves into package-private wiring classes in
  `com.helio.api`, constructed in the same order; the constructor signature, the public members, the logger name and
  the route tree (text and concatenation order) stay identical.
- `model.scala` (918): top-level domain types move, by cohesive group, into new files in `com.helio.domain.model`
  (each sealed trait with all its cases and its companion).
- `PipelineStep.scala` (424): `object PipelineStepKind` moves to its own file.
- `DataSourceProtocol`, `PipelineAnalyzeProtocol`, `PipelineStepProtocol`, `PipelineProtocol`: the request/response
  case classes and their companions move to new files in the same package. The protocol traits, every implicit
  format inside them and the trait linearization stay exactly as they are.
- `AssistantProposalToolSchemas.scala` (655): the private schema/example values move into package-private helper
  objects; the five public `ClaudeTool` values keep their names and their exact text. A new golden test pins the
  serialized tools. The schema-drift check and `OutputKindDriftSpec`, which read that file as text, are re-pointed to
  the new file set (proven still live by mutation).
- `ApiRoutes.scala`'s route tree moves verbatim into a package-private class alongside the wiring holders.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. Structure-only refactor of production code with no behaviour change (`skip_specs: true`).

## Non-goals

- Any behaviour change, bug fix or format change. A defect found while splitting becomes a follow-up triage
  escalation.
- Files of sub-waves 5a, 5c, 5d, and the files the parallel HEL-1961 lane edits.
- Moving any implicit JSON format between traits or changing trait linearization.
- Flyway migrations, SQL text, Slick queries.

## Impact

Production sources in `com.helio.api`, `com.helio.api.protocols.{sources,pipelines,assistant}` and
`com.helio.domain.model`. No API, schema, wire or log change. One new test suite (tool-schema golden) and its fixture.
