## Why

A REST source that hits a rate limit fails its whole run on the first HTTP 429, even when the API says exactly when to
come back. Since HEL-1013 a paged pull issues up to 100 requests in a burst, so rate-limited APIs fail paged sources
routinely, and there is no way to slow the pull down.

## What Changes

- The engine read of a REST source (every page; runs, dry runs, the source sample and pipeline previews) retries an HTTP 429,
  honoring `Retry-After` (delta-seconds or HTTP-date), otherwise exponential backoff with jitter. Retries are bounded
  by a per-request retry count and a per-request total wait, and never wait past the paging time budget.
- Exhausted or impossible retries fail with a curated, body-free message; the cause is logged.
- A new optional `rateLimit` object on the REST source config: `maxRetries`, `maxWaitSeconds`, `retryOn503`,
  `minIntervalMs` (a client-side throttle between requests of one read). Validated with `400`; unknown keys refused.
- Interactive single-request paths (create, infer, test, preview, propose-time dry run) do not retry or throttle.
- Every non-429 status (and 503 unless opted in) keeps today's terminal behavior and message.
- `rateLimit` reaches the JSON schemas, proposal- and assistant-authored sources, and helio-mcp's REST tools.

## Capabilities

### New Capabilities

- `rest-source-rate-limit`: retry of rate-limited REST reads and the optional client-side throttle.

### Modified Capabilities

- `rest-source-pagination`: a 429 (and an opted-in 503) on a page is now retried before it fails the whole fetch;
  the base requirement's "No backoff or retry is performed" is removed.

## Impact

- Backend: `domain/connectors` (`RestRequestIssuer`, `RestPagedFetch`, `RestApiConnectorDriver`, new retry/throttle
  module), `RestApiConfig`, `DataSourceProtocol`, `PipelineProposalProtocol`/`PipelineProposalService`.
- Schemas: `schemas/sources/data-source.schema.json`, `schemas/pipelines/create-pipeline-request.schema.json`,
  `schemas/pipelines/pipeline-proposal.schema.json`.
- helio-mcp: REST source zod schema, forwarding sites, tool description (deploy is the owner's).
- No migration (config is JSONB). No frontend change.

## Non-goals

- A UI for the new fields (follow-up; HEL-1907 edits REST config after creation).
- Retrying other 5xx, transport failures or timeouts.
- A throttle shared across concurrent runs or sources (the throttle paces one read).
- Retry on the ephemeral bare-URL infer/test path or connection tests.
