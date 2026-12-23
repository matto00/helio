# HEL-2227: Sheets request isn't rebuilt from its parameters on config edits, inline roots or proposals

## Description

A Google Sheets source keeps its spreadsheet and range in `parameters` and builds its REST request from them on create. A config PATCH, an inline root and an agent proposal do not rebuild that request, so the stored request and the parameters can disagree. Rebuild the request in one place on every path.

origin_kind: followup
origin_ticket: HEL-514

## Acceptance Criteria

(Derived from the description and the driver brief; the ticket itself has no AC section.)

- The Sheets request (endpoint, method, query, body, root selector, row shape, pagination, rate limit) is derived from `parameters` by ONE function, called on every path that writes a Sheets source config or reads with a client-supplied Sheets config.
- Every such path, written to then read back, stores (or reads with) the request the parameters imply. Red first per path.
- The googleSheets feature flag (HEL-2216) is not weakened: a refused request never reaches the rebuild and stores nothing.
- HEL-2228 (credential retired on auth-kind change) and HEL-2225 (row-cap notice on create) do not regress.
- The user-visible request does not drift for a row whose stored request already matches its parameters; a stored row that disagrees is repaired on its next config write and otherwise left alone. No migration.

## Premise validation (orchestrator, Setup)

See `.concertino/runs/HEL-2227/evidence/premise-validation.md`. Summary: the config PATCH gap is real. Inline-root CREATE and proposal APPLY already rebuild (both go through `SourceService.createRest`). The proposal ANALYZE preview and the `infer` / `test` routes read a client-supplied Sheets config without rebuilding it.
