## Why

Every `rest_api` and `sql` read is capped at one global `MaxRunRows = 1000`, and every REST 2xx body at 8 MiB. A
12-row roster and an 11,000-row reference dictionary get the same bound, so a lookup over Sleeper's player dictionary
(~11,000 rows, one ~14.6 MB document) cannot be built: the body read fails at 8 MiB, and even a smaller body would be
cut at 1000 rows. Owner rulings 2026-12-02 (escalation answered): option A, ceiling 25,000, no virtualization gate,
fold the body limit in.

## What Changes

- REST and SQL source configs accept an optional `rowCap` (integer 1..25,000). Absent means exactly 1000, as today.
  A value outside the range is a `400` naming the ceiling at every write path; it is never clamped.
- REST source configs accept an optional `maxResponseBytes` (bounded by a measured hard ceiling in code, sized to
  cover ~15 MB). Absent means today's limit (Pekko `max-to-strict-bytes`, 8 MiB). Over the ceiling is a `400`.
  Reads above the default body limit take a per-instance permit so concurrent large reads cannot exhaust the heap.
- The effective row cap and body limit are derived in one place (`SourceReadLimits`), alongside `MaxRunRows`.
  No call site re-literals `1000`.
- `truncatedReads` entries (live run result and persisted run record) carry `rowCap`, the cap actually applied; the
  truncation notice and the create-time `rowCapNotice` name the effective cap.
- Over-limit source files touched are split so none grows (fix-in-PR).

## Capabilities

### New Capabilities
- `source-read-limits`: per-source `rowCap` and `maxResponseBytes`, their hard ceilings, validation, the single
  derivation of the effective limits, and the large-read permit.

### Modified Capabilities
- `pipeline-run-truncation-reporting`: the cap becomes per-source; `truncatedReads` and the notices report the
  effective cap.
- `rest-source-pagination`: the per-response size limit becomes the source's effective body limit.

## Impact

- Backend: source config models/payloads/codecs, `SourceService`, pipeline inline-root and proposal paths, REST
  issuer, SQL fetch, engine source load, truncation types and notice, `CreateSourceEnvelope`, run-record persistence.
- Contracts: `schemas/sources/*` (REST/SQL config), `schemas/pipelines/pipeline-run-record.schema.json`, run-result
  `TruncatedReadResponse`, pipeline create/proposal schemas; seam test. helio-mcp source/proposal input schemas.

## Non-goals

- No source-form UI for `rowCap`/`maxResponseBytes` (configurable through the API, helio-mcp and the assistant).
- No route to change the limits of an existing source: they are set at creation (sources have no config-update route
  today; a referenced source cannot be deleted, so raising a cap means a new source). Follow-up via triage.
- No change to CSV/static/dataset/text/PDF/image reads (uncapped today), `SampleMax`, draft-preview limits, payload
  history caps, or the HEL-1133 write-back cap.
- No tier gating; no operator env var for the ceilings.
