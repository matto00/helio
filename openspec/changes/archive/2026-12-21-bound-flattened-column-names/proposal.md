## Why

Flattening writes a parent's full name into every nested field's column name, so one long key over many children costs key length × children. A 223 KB reply was measured to allocate 788 MB. It is in production and reachable by any signed-in user.

## What Changes

- `JsonFlattener` counts the characters it is about to build over the whole batch of rows, before building them, and refuses past a limit.
- The refusal is a read-limit error: one fixed text, no key in it, 422 on every route that already answers read limits, `fetchError` on create, the curated message in a run's log.
- Schema inference, refresh, preview and runs go through the same check, because all of them must call it to get the map classification.
- `SchemaInferenceEngine.displayName` becomes linear in the name's length (today it copies the whole word for each character).

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `nested-json-flattening`: a bound on the text of nested column names, and linear display names.

## Impact

Backend only: `JsonFlattener`, `SchemaInferenceEngine`, `SourceReadLimits`, `EngineSourceLoadOps`, `SourceRefreshPreviewOps`, the REST and SQL drivers' inference. No schema, route shape, migration or frontend change.

## Non-goals

- Column count and row width: already bounded by the value, estimate and rows-pool limits (design D6).
- Hash-colliding key names and other CPU costs of classification: raised as a follow-up, not fixed here.
- HEL-869, HEL-1031, and header-row shaping (HEL-2203).
