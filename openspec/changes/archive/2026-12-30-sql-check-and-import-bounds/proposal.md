## Why

HEL-2338 (Stricter read-only check for SQL sources) and HEL-2339 (Bounded checks for dashboard imports). Details in Linear.

## What Changes

- The shared read-only check decides from the token position whether a word is a column label, for every dialect that uses it.
- A dashboard import, a layout write, a layout repair and a panel's output controls get the existing request name limit, and their id checks use collections that suit caller-chosen ids.
- The layout geometry check does its work in one ordered pass and reports a bounded number of problems.
- Ordinary queries, exports, imports and layout writes behave as before.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `read-only-sql-guard`: where a column label is accepted.
- `request-name-limits`: also covers dashboard and panel ids a caller chooses.
- `dashboard-export-import`: bounded checks for imports.

## Impact

Backend only: `domain/connectors` (the shared check), `services/dashboards`, `services/panels` (layout checks), `domain/panels` (output controls). No migration, no schema or route change, no new dependency.
