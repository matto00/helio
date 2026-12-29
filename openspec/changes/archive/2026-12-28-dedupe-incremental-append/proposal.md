## Why

A webhook source that adds rows (HEL-606) stores every accepted delivery. A row sent again, or a whole delivery sent again (a Stripe retry, a GitHub
Redeliver, a sender's own retry), is stored twice, and the pipeline dedupe step can only hide that after the duplicates have used up the 10,000-row cap.

## What Changes

- A webhook source in `incremental` mode can have a **row key**: one to ten column names and which row to keep, `last` (the newest to arrive) or `first`.
  A row whose key is already stored replaces the stored one or is left out. The form starts on "Keep the newest row".
- A separate setting, **off by default**, skips a delivery that was already received, by the id its sender gives it: Stripe's event `id`,
  GitHub's `X-GitHub-Delivery`, or an `Idempotency-Key` header of the user's own system.
- Both can be set, changed and removed on the source's page. Doing so removes no stored row.
- The page counts what was left out, replaced and skipped, and the rows and deliveries that could not be compared.
- A key that is set makes "its rows are added twice" untrue, so those texts now follow the settings.
- V176, additive: a key hash per stored row, counters, and a table of remembered delivery ids.

Without a key and with the setting off, and in `replace` mode, a source behaves exactly as today. No flag changes; the cap stays 10,000.

## Capabilities

### New Capabilities
- `incremental-append-dedupe`: the row key, repeated deliveries, what is counted and shown, limits, and how it relates to the pipeline dedupe step.

### Modified Capabilities
- `incremental-source-sync`: adding rows, switching the mode and the texts refer to the new settings.
- `webhook-ingest-source`: what create accepts, what is editable, and what the signed page says about repeats.
- `source-config-edit`: the config keys a webhook source accepts.
- `datasource-edit-delete`: the same list in the PATCH requirement.

## Impact

Backend: webhook store, ingest, config edit, V176. Frontend: webhook form and source page. Contracts: `schemas/sources/`, the API contract skill,
connector README and inventories. `helio-mcp`: checked for texts that name webhook config or repeats; it creates and edits none today.

## Out of scope

The pulled syncs (HEL-2279 SQL, HEL-2280 REST), whose default key can be their cursor; removing duplicates already stored; ordering by an event time.
