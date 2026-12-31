## Context

`DataSourceWriteOps.upsertInferredSchema(id, schema, ...)` is `UPDATE data_sources SET inferred_schema = ? WHERE id = ?`. Every reader calls it
with the source it loaded before a read that can take a minute.

### Who reads, who writes

"Guarded" means: the write already checks, under the source's row lock, what the read was based on.

| Actor | Settings it reads with | What it writes, and when | Today, when an edit lands in between |
| --- | --- | --- | --- |
| Refresh / "Re-read columns" / "Refresh source" (`POST /api/sources/:id/refresh`; REST, SQL, GCS, S3, BigQuery, Snowflake) | the row loaded at its start | columns, at its end, by id | **old columns replace the new ones** |
| A config edit's own read (REST, SQL, GCS, S3; BigQuery's free description) | the settings it just saved | columns, at its end, by id | **a slower first edit replaces the second edit's columns** |
| A create's first read, any kind (UI, agent, helio-mcp, inline pipeline root) | the settings it just inserted | columns, at its end, by id | **same fault**: the new source is listed, so it can be edited |
| Twitch refresh; CSV, text, PDF, image refresh and create | the row | columns, by id | no such edit exists (only a rename); same method |
| A Snowflake edit; a tuning-only edit | none | settings only | nothing to overlap |
| Agents and helio-mcp | as an edit or a create above; there is no refresh tool | the same service | as above |
| Webhook delivery and settings edit | the stored settings | columns and rows, under the row lock | guarded (`WebhookStoreResult.Changed`, `WebhookSettingsMarker`) |
| Dataset rows and declared fields | the declaration | under the row lock | guarded; it has no settings |
| A pipeline run, manual or scheduled | the row | an **Output's** columns; with a write-back step, a dataset source's, under the row lock | not affected: a dataset has no read settings |
| The start-up migration of old REST sources | none | settings only | an old-form source cannot be read at all |

So the driver's list is wrong in two places: webhook is already guarded, and no run or schedule writes the columns of a source that has settings to edit. It is also too short:
two edits, and a create with an edit, have the same fault.

## Goals / Non-Goals

**Goals:** the ticket's three points, for every writer above that is not guarded.
**Non-Goals:** see `proposal.md`.

## Decisions

**D1. The guard is a comparison on the locked row, in the one write.** `upsertInferredSchema(readWith: DataSource, schema, updatedAt, user)`
takes the source the read was made with, not an id, so no caller can skip it. In its transaction: select the row `FOR UPDATE`; none →
`NotFound`; its column settings differ from `readWith`'s → `SettingsChanged(current)`, nothing written; else update and answer
`Stored(source)`. The result is a sealed `ColumnsWrite`, so each caller must handle all three.
- `FOR UPDATE` first, because under READ COMMITTED a plain select could see the old settings while an edit on another instance is uncommitted,
  and the update would then wait for it and overwrite. With the lock, the select waits and sees the edit.
- Order the other way round (the late read commits first, the edit after) is right already: the edit's read is stored later.
- Rejected: `updated_at` as the condition. A rename, another refresh and a webhook delivery move it, so harmless overlaps would be refused, and a
  refused BigQuery or Snowflake refresh has already been billed.
- Rejected: a settings version column (V181). It would add one thing, refusing a read across an edit and an edit back (D3), which is not wanted.
- Rejected: a condition inside the `UPDATE` on the config text. Stored text can differ from what the code writes for the same settings (older
  rows), which would refuse for ever.

**D2. Only settings that shape the columns count.** New `ColumnSettings` (`infrastructure/persistence/sources`) names, per kind, the settings that
do not: REST `pagination`, `rateLimit`, `rowCap`, `maxResponseBytes`; SQL `rowCap`, `tlsMode`; BigQuery and Snowflake `rowCap`; every other kind
none. Two sources have the same column settings when their config JSON without those keys is equal, each side taken through the codec first
(`rowToDomain(domainToRow(_))`), so an in-memory source and its stored row always compare equal.
- `SourceConfigEditService` decides "does this edit read again" from the **same** object for REST and SQL (`RestShaping` and the `query` test go),
  so the two cannot drift. Hence: a read is refused only if the edit in between reads again itself, Snowflake apart, whose edit never reads.
- Why not the whole config: edit the endpoint, then the row cap from another tab or agent while the first read runs. The second edit reads
  nothing, so refusing the first read would leave the columns from before both edits, with nothing to correct them.
- GCS and S3 count `rowCap`: their edit re-reads for it.

**D3. Stated answers.**
- *Two edits, one after the other:* the second edit's columns stay, whichever read ends first. If the second edit's own read fails, the columns
  from before both edits stay and the second edit says it could not read, as today.
- *An edit and an edit back to the same settings:* a read begun before both is stored: it was made with the settings now in force. Between it and
  the last edit's own read, the later to end wins, as between two refreshes of an unedited source.
- *A Snowflake edit during a refresh:* the refresh is refused and the columns from before stay until the user re-reads them, as after any
  Snowflake edit.

**D4. The answers.** `ColumnReadAnswer` (`services/sources`) holds the text and the one mapping from `ColumnsWrite` to a refresh's answer:
`Stored` → the source, `NotFound` → the existing 404, `SettingsChanged` → `ServiceError.Conflict` (409, existing). No audit row is written, as for
any failed refresh.
- Text: **"This source changed while it was being read; try again"**, the existing connector sentence ("This connector changed while it was being
  read; try again", `OAuthTokenMessages.ChangedWhileRead`) with "source". It is the one new text (`messages.md`).
- The page needs no change: the edit form shows "The old columns stay. The source could not be read: ..." and "Refresh source" shows the text.
- An edit or a create: `200`, `fetchError` = the text, no `inferredSchema`, and `source` = the row **now** (`SettingsChanged.current`), because
  answering with the first edit's settings would put them back on the caller's page. An edit's answer carries the stored column list
  (`previous` takes the source to answer with); a create's carries none, as on any failed first read.

**D5. Files kinds** go through the same method with the source they hold. Their settings never change, so they always store. The four file refreshes keep
answering as today: with the list from before the refresh (`source-read-limits`, pinned by `PreviousListAnswerSpec`), and `200` when the source was
deleted meanwhile.

## Risks / Trade-offs

- One more row lock per stored read, on one row, and the transaction holds no other row lock while it waits: no
  deadlock.
- A refused warehouse refresh was billed. The alternative is to store wrong columns.
- A new kind or a new setting is column-shaping by default, so a forgotten entry refuses too much, never too little. A spec pins each kind's
  editable keys against the list.

## Shared files

HEL-2258: `.claude/skills/helio-api-contract/SKILL.md` only (another line). HEL-2279 (design stage, no code yet): will change how a synced SQL source
refreshes, so `SourceRefreshPreviewOps.scala`; its own design re-checks config under `lockSource`. HEL-2338: `SKILL.md` only.

## Planner Notes

Self-approved: no migration, no new control, one new text built from an existing sentence, 409 for the late refresh, no browser test (no page
behaviour changes).
