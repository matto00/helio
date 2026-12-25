## Why

Some failures of a database driver are not handled as a failed connection (HEL-2256, first part).

## What Changes

- Driver errors become an ordinary connection failure on every SQL source path, and release what the read held.
- No API, schema, frontend, dependency or migration change. No login method that works today changes.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `sql-database-connector`: a requirement that driver errors are ordinary failures that release what they held.

## Impact

`backend/src/main/scala/com/helio/domain/connectors/Sql*.scala`.

## Non-goals

- The connection deadline (second part of HEL-2256).
- Other outbound clients.
