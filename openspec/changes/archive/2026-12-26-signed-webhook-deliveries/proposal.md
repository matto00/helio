## Why

A webhook source accepts only an `Authorization` token. GitHub and Stripe cannot send one: they sign the body. Users
therefore cannot connect either service directly, and the owner wants both before launch.

## What Changes

- A webhook source gets an optional `service`, chosen at create: `github` or `stripe`. Without one it is a token source,
  exactly as today.
- The ingest endpoint accepts a delivery signed the way the service documents (`X-Hub-Signature-256`,
  `Stripe-Signature`), checked over the raw body. The body of a signed delivery is read before the sender is known, so
  that read gets its own small limits, apart from the memory other reads share.
- A signing secret per source, encrypted in the connector credential store: Helio creates GitHub's and shows it once; the
  user pastes Stripe's. New owner route `/api/data-sources/:id/signing-secret`; migration V173.
- Stripe deliveries more than 5 minutes from now by their signed time are refused. GitHub's `ping` is answered and stores
  nothing.
- The status call and source page show the result of the last verified delivery.
- A password reset also deletes signing secrets.
- The form and source page gain the service choice, setup steps and secret controls.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `webhook-ingest-source`: signed deliveries, signing secrets, and the page that sets them up.
- `password-reset`: a reset deletes signing secrets.
- `client-ip-rate-limiting`: signed deliveries get their own, larger budget.

## Impact

Webhook ingest route and services, source persistence, one migration, the reset transaction and its notice, sources UI,
schemas, docs. No new dependency.

## Non-goals

Other services; a user-defined header and algorithm; deduplication or replay memory (HEL-609); append mode (HEL-606);
event-specific mapping or an event-name column; changing a source's service after create; an MCP tool.
