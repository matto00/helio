## Why

CONTRIBUTING.md caps a source file at ~400 lines. Three source-service files under
`backend/src/main/scala/com/helio/services/sources` are over it (2,474 lines, re-measured at 1c0faea99, after HEL-1961
changed `SourceService.scala`): `DataSourceService.scala` 1531, `SourceService.scala` 505, `ContentSourceSupport.scala`
438. This is sub-wave 5d (HEL-1985), the last sub-wave of the backend main-file wave of the file-length cleanup
backlog; 5a (persistence) and 5b (api/protocols/model) are merged, 5c (engine/services) is in flight.

## What Changes

- Split each of the three files into cohesive files in the same package (`com.helio.services.sources`), each at or
  under ~400 lines, by moving whole members verbatim into package-private self-typed traits mixed into the original
  class/object (design D1), and top-level types into their own files with unchanged fully qualified names (design D3).
- `DataSourceService`, `SourceService` and `ContentSourceSupport` keep their names, constructors and every public /
  `private[services]` member reachable on the same type with the same signature, so no call site or test changes.
- Comment and doc pointers that name a moved member's file (`docs/live-draft-preview.md`, production comments) are
  updated; test-file comments are left untouched and recorded.
- Structure only: routes, JSON, SQL, error/refusal messages, the ExecutionContext each Future runs on, logger
  identity, initialization order and public signatures are unchanged.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. This is a production-code structural refactor with no behaviour change (`skip_specs: true`).

## Non-goals

- Any behaviour, query, migration, API, JSON, message-text or test change. A defect found while splitting becomes a
  follow-up triage escalation.
- 5c files, `domain/connectors/**`, `domain/engine/**` (HEL-1963 in parallel), and the 5b stale pointers to
  `DataSourceProtocol.scala` in ConnectorRegistry/SqlConnectorDriver/DataSource/ConnectorRegistrySpec.
- Test files (no edit expected; import-only edits allowed only if a type's FQN had to change, then they stay at or
  under 400 lines).

## Impact

Three production files in `com.helio.services.sources` plus new sibling files in that package; one doc and comment
pointers. No runtime, schema or wire change.
