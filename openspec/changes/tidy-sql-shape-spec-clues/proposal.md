## Why

HEL-2102 left two weaknesses in `SqlConnectorConfigShapeSpec`. The URL-syntax host loop binds its result with
`val Left(msg) = result` inside `withClue`; a non-`Left` result throws a `MatchError`, which `withClue` does not
decorate, so the failure does not say which host slipped through. And the dialect-refusal case checks `execute`'s and
`testConnection`'s messages in one test: a wrong `execute` message stops the test before `testConnection` is ever
checked, hiding a second defect.

## What Changes

- The URL-syntax host loop matches its `Either` explicitly; a non-`Left` result fails with a ScalaTest failure that
  carries the host clue (and the unexpected value).
- The single "execute and testConnection" test becomes two tests, one per entry point, each asserting its own message
  and its own never-asked resolver, each matching its `Either` explicitly.
- Mutation proof, before and after, committed as `.txt` evidence in the change dir.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. Test-only change (`skip_specs: true`).

## Non-goals

- No production code change.
- No other spec; no change to which resolver the spec uses (HEL-2102's never-public, loopback-only recording
  resolver stays).

## Impact

- `backend/src/test/scala/com/helio/domain/connectors/SqlConnectorConfigShapeSpec.scala` only (122 lines; stays far
  under ~400).
