## Why

Each delivery to a webhook source replaces all of its rows, so a source fed one event at a time only ever holds the last event.
This is part 1 of incremental sync: webhook sources can add rows instead. SQL and REST follow in their own tickets and reuse the
setting, the store and the cap.

## What Changes

- A webhook source has a sync mode: `replace` (default, as today) or `incremental`. It is chosen at create and can be switched later.
- In `incremental` mode a delivery's rows are added after the stored ones, in one transaction.
- Stored rows are capped (proposed: the newest 10,000 rows, 16 MiB of text, and a bound on the memory needed to read them). The oldest
  are dropped, and the source page and every run that reads the source say so.
- Columns of different deliveries merge into one list that only grows.
- Preview of an incremental source shows its newest rows.
- Migration V172: two columns on `webhook_payloads` and one small per-source table.
- `measurements.md` compares caps of 10,000 and 25,000 rows for the owner, who sees them before the merge.

## Capabilities

### New Capabilities
- `incremental-source-sync`: the sync mode of a source, how rows accumulate, the cap, and what the app says about dropped rows.

### Modified Capabilities
- `webhook-ingest-source`: create and config edit accept the mode; the replace rule applies to `replace` mode; the source page and the
  flag cover the mode.
- `pipeline-run-truncation-reporting`: dropped rows make a run partial; its notice, the count names' wording and `rowCap` for such a read.
- `pipeline-run-execution`: the run result's truncation fields cover that case.
- `source-config-edit` and `datasource-edit-delete`: a webhook source's `syncMode` is an editable config.
- `dataset-write-auto-run`: an empty delivery that adds nothing schedules no run; one scheduling covers a source's earlier deliveries.
- `connector-spi`: the sync marker is for the SQL and REST changes; a webhook source passes none.
- `nested-json-flattening`: the repeated-name limit applies per accepted delivery, not to the total of the stored rows on read.

## Impact

Backend: webhook ingest, the webhook store, the engine's webhook read, the config edit route, the run truncation notice. Frontend: the
webhook form and the webhook section of the source page. Schemas, API reference, connectors README, user-data and teardown docs.

## Non-goals

SQL and REST incremental reads and watermarks; removing repeated rows (HEL-609); backfill (HEL-610); object storage, CSV and dataset
sources; a cap the user can set; changing the 10,000-row auto-run limit.
