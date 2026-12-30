## Why

A saved BigQuery or Snowflake source can't be edited: the API answers `400`, the app shows no form and helio-mcp's edit is
refused. To change a query or a row cap the user has to create a new source, enter the key again and rebuild every
pipeline on it. The owner wants this before launch.

## What Changes

- `PATCH /api/data-sources/:id` with `config` accepts `query` and `rowCap` on a BigQuery source that reads a query, `table`
  and `rowCap` on one that reads a table, and `query`, `database`, `schema` and `rowCap` on a Snowflake source.
- Settings that decide where the stored key is used, or who pays, stay fixed: project, location, dataset, account, user,
  role, warehouse and the key.
- An edit never causes a billed read by itself. BigQuery's columns come from a free dry run or the table's description.
  Snowflake is not contacted by the edit; the user confirms the re-read in the app, which then uses the existing refresh.
- The source page offers "Edit settings" for both kinds, with a "Re-read columns" button that states its cost before it reads.
- helio-mcp `update_data_source` accepts the new keys.
- Messages advise changing the row cap or the query again, and no longer name a root selector these kinds don't have.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `source-config-edit`: `bigquery` and `snowflake` sources become editable.
- `billed-source-reads`: a billed kind may accept an edit, which drops its loaded sample.
- `snowflake-connector`: the config is editable in part.
- `mcp-edit-in-place-tools`: the tool's accepted keys.

## Impact

Backend config edit service, BigQuery driver, message texts; frontend sources feature; helio-mcp; the patch request schema;
the API contract skill, the connectors README and `docs/snowflake-sources.md`. No migration, dependency or flag change.

## Non-goals

- Turning a flag on, or testing against a live account.
- Changing the project, account or key of a saved source; switching a BigQuery source between a table and a query.
- A refresh tool in helio-mcp, or a preview of BigQuery sources on the source page.
