## Why

HEL-1914 (043285d28) routed every covered dashboard write re-check through the V150 SQL function
`helio_dashboard_write_access`. Two comments still describe the pre-HEL-1914 state:

- `DashboardWriteAccessRevoked`'s scaladoc says it is raised by "a privileged (RLS-bypassing) dashboard write". Since
  HEL-1898/HEL-1914 it is also raised by dashboard field writes (PATCH, auto-layout) and the form-submit append, which run
  on the app pool (`withUserContext`, NOBYPASSRLS). The `DashboardWriteGuard` trait scaladoc has the same word
  ("every covered privileged dashboard write").
- V150's header names `DashboardWriteAccess.currentAction` as a separate Scala predicate kept in step by
  `DashboardWriteAccessParitySpec`; HEL-1914 deleted the Slick predicate (the name `currentAction` survives
  only as a thin caller of the function) and renamed the spec.

## What Changes

- Reword the `DashboardWriteAccessRevoked` and `DashboardWriteGuard` scaladocs to state which pool each covered write
  runs on, and that the check itself always runs as `helio_privileged` inside the SECURITY DEFINER function.
- Add a short note to the `DashboardWriteAccess` object scaladoc that V150's header comment is known-stale and why it
  stays (Flyway checksums comments; the file must never be edited once applied).

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. Comment-only change; no behaviour, route, schema or spec requirement changes.

## Non-goals

- Editing V150, or adding V151 (or any migration) only to change a comment or a `COMMENT ON FUNCTION`.
- Any code, test, route, schema or frontend change.
- Other files touched by sibling lanes HEL-1915 and HEL-1919.

## Impact

`backend/src/main/scala/com/helio/infrastructure/persistence/dashboards/DashboardWriteAccess.scala` and
`DashboardWriteGuard.scala`, scaladoc lines only.
