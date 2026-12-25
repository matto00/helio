## Why

Every Helio source pulls data or holds typed-in rows. A system that can only push has no way to feed a pipeline. This
change adds a source that receives JSON over a token-gated URL; HEL-606, HEL-609 and HEL-610 build on it.

## What Changes

- New source kind `webhook` ("Incoming webhook"), config `rootSelector?`, on a new `push` transport.
- Public route `POST /api/ingest/webhook/:sourceId`, outside the session tree, gated only by the source's ingest token
  in `Authorization: Bearer`. The body becomes the source's rows (replace) and its inferred schema, in one transaction.
- Owner routes under `/api/data-sources/:id/ingest-token`: create or rotate (the token is shown once), status, revoke.
- New storage: `webhook_payloads` (accepted posts) and `webhook_ingest_tokens` (hashes), migration V170.
- Limits: 2 MiB, 10,000 rows, 1,000 columns, JSON depth 64, 10 s to send the body, 30 posts per minute per source,
  600 requests per minute per client address.
- An accepted post schedules an auto-run of pipelines that read the source: at most one per pipeline and four per owner
  in 60 s, never pushed back by further posts.
- A password reset also revokes the account's ingest tokens.
- Flag `webhookSource`, off for every tier.
- Frontend: tile, form, and a detail section with the URL, token controls and last delivery.

## Capabilities

### New Capabilities

- `webhook-ingest-source`: the kind, the ingest endpoint, its token, limits, storage behaviour and flag.

### Modified Capabilities

- `connector-registry`: lists the `webhook` kind and `push` transport.
- `connector-brands`: a flagged `webhook` brand.
- `client-ip-rate-limiting`: a per-address budget for the ingest route.
- `dataset-write-auto-run`: an accepted post schedules an auto-run under its own spacing rules.
- `password-reset`: a reset revokes ingest tokens.

## Impact

Backend routes, source services, persistence, engine load arm, flags, one migration; frontend sources feature; schemas;
docs and skills. No new dependency. Existing kinds and routes are unchanged.

## Non-goals

Append, dedupe, replay, provider signatures (HMAC), editing the selector after create, an MCP tool, non-JSON bodies.
