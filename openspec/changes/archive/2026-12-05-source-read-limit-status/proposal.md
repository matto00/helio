## Why

A source read refused by a read limit answers 502 on the sample, infer, refresh and source-preview routes and 422 on
run, dry run and step/Output preview. Some limit refusals (a body over `maxResponseBytes`, the `maxRequests` cap) are
not classified as limits at all, so the saved step preview, a dry run and a run show the generic "Pipeline execution
failed" instead of a message that names the limit and how to raise it. A limit refusal is the caller's configuration,
not an upstream failure, so 502 is wrong.

## What Changes

- A config or data source read-limit refusal answers **422** with its curated message on every route that reads a
  source and fails on a read error (sample, `/api/sources/:id/preview`, `/api/sources/:id/refresh`, REST/SQL infer,
  `analyze-proposal`, pipeline dry run, step preview, Output preview). A run records the same curated text in `errorLog`.
- A stored out-of-range `maxResponseBytes` is classified as a limit on the non-engine routes too.
- Owner ruling 2026-12-05: the two busy refusals (instance large-read/default-read pool full; per-account slot cap)
  answer **503 with `Retry-After`** on the same routes, with their message unchanged.
- A REST body over its body limit gets a curated message naming `maxResponseBytes`, the limit in force and how to
  raise it (replacing the bare "Request failed").
- The curated `maxRequests` message is classified as a limit, so it reaches a run, dry run and step preview unchanged.
- Upstream failures (HTTP errors, unreachable hosts, unparseable bodies) keep 502 where they answer 502 today.

## Capabilities

### New Capabilities

### Modified Capabilities

- `source-read-limits`: one status per refusal class on every source-reading route; curated body-limit message;
  `maxRequests` reaches run paths curated.
- `source-sample-api`: a limit refusal is 422 (busy 503), not 502.

## Impact

Backend `services/sources` (sample, infer/test, refresh/preview), `services/pipelines` (`PipelineRunSupport`,
`PipelineProposalAnalyze`), `domain/engine/SourceReadLimits`, REST driver body-read error, `ServiceError` /
`ServiceResponse` (503 + `Retry-After`). CLAUDE.md "Per-source read limits" and sample route bullets. Clients: no
frontend or helio-mcp branch found on 502/422 for these routes (re-verified in tasks).

## Non-goals

- The SQL whole-read deadline stays the generic "SQL execution failed" (HEL-1963 D2a).
- Create, config-PATCH, the connection test, the inline-root schema dry run (pipeline create, proposal validate/apply, patch-set resolver) and an inline root's create-time fetch on both proposal apply routes (`201` blocked run, curated `blockedReason`) keep their shape: they do not fail on a read error.
- CSV/text/PDF URL fetch limits (`CsvLimits`) are not HEL-1012 source read limits and are unchanged.
- No change to HEL-1943's SQL guard/driver files.
