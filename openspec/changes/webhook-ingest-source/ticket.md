# HEL-604: Inbound webhook endpoint per source (scoped token, payload → rows)

## Description

Medium; parent epic HEL-428; milestone v0.10 Connectors. The ticket text was supplied by the driver: this run has no
Linear tool. The original body predates the pipelines remodel, so "DataType" is read as the source's rows and
`data_sources.inferred_schema`, and its migration numbers and file paths are ignored.

A webhook source kind with a stable inbound path (e.g. `/api/ingest/webhook/:sourceId`) and a per-source ingest token,
distinct from session and PAT. The inbound route is outside the authenticated session tree. It parses the JSON body,
applies the row selector (reusing the REST response shaping where practical), infers and validates the schema, and
replaces the source's rows. Errors are curated; oversized payloads are rejected.

## Acceptance Criteria

- AC1: A POST with the correct scoped token ingests the payload into the source (replace mode); a wrong or missing token
  is rejected 401/403 without leaking whether the source exists.
- AC2: The ingest token is redacted in every API response; rotating/regenerating it is possible.
- AC3: Malformed/oversized payloads give curated errors, not 500s.
- AC4: The endpoint is reachable without a user session but strictly token-gated.
- AC5: Backend route + service tests incl. auth rejection.
- AC6: Backward-compatible; additive kind + additive route.

## Out of scope

Append + watermark (HEL-606), dedupe (HEL-609), backfill/replay (HEL-610): leave seams, build none of them.

## Driver additions (choices of the driver, not owner rulings)

- Behind the flag `webhookSource`, off for every tier: no tile, no create, and the ingest endpoint refuses in the same
  indistinguishable way.
- Token shown once, stored as a hash, compared in constant time, rotatable and revocable, sent in a header only.
- Body bounded while it streams with a read deadline; depth, column count and same-hash guards before anything big is
  built; rate limits per source and per client before expensive work.
- Writes run under the source owner's RLS context; tested with a real non-superuser role.
- Concurrent posts, and a post during a run: last complete write wins, never a mix; a failed post keeps the old rows.
- Migration V170 is reserved. Name this apart from the existing pipeline-run hook (`/api/hooks/run`).
