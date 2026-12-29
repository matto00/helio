## Context

`SourceConfigEditService.patch` serves REST and SQL edits: overlay the patch on the stored payload, decode, validate as
create does, write once with `dataSourceRepo.update`, then re-infer through `CreateSourceEnvelope` when a data-shaping key
changed. `GcsSource` and `S3Source` get their flag check there and then a fixed `400`. Both kinds share their read code
(`ObjectStorageDriverCore`), config field names and form parts (`ObjectPathFields`). Since HEL-2284 schema, preview and run
all read the rows up to `rowCap`.

## Goals / Non-Goals

**Goals:** one edit path for four source kinds; one set of rules for both object kinds; no reach for the stored key beyond
the bucket it is used on.

**Non-Goals:** changing what REST and SQL edits do; any change to the drivers' reads; entering a new key on an edit.

## Decisions

**D1. Editable: `rowCap`, `objectKey`, `objectMatch`, `refreshMode`, `format`. All data-shaping.**
None of them changes the host or bucket the key is sent to. `rowCap` is shaping here, unlike on REST and SQL, because the
columns come from exactly the capped rows (HEL-2284): leaving it tuning-only would put schema and run out of step.
`null` clears `rowCap`, `objectMatch`, `refreshMode` and `format`; `null` on `objectKey` is a `400`.

**D2. Fixed: `bucket`, `region`, `endpoint`, `serviceAccountKey`, `accessKeyId`, `secretAccessKey`**, and the read-only
response fields `clientEmail`, `hasServiceAccountKey`, `hasAccessKey`. Naming one is a `400` "`<key>` cannot be changed after
the source is created", with "; create a new source" for these kinds. HEL-2274's rule asks for the credential again when a
Connector moves; an edit has no way to take a key, so the move is refused, which is stricter. A patch that repeats the
stored bucket is refused too: the key set is checked, not the value.
The fixed set must be per kind: `endpoint` is editable on REST and fixed on S3. The editable and fixed sets become one
small per-kind value passed to `keyError`, not a growth of the shared `CreateOnly` set.

**D3. An access token may make these edits**, as it may for a REST endpoint path or a SQL query. `objectKey` selects
only inside the stored bucket (it is percent-encoded into the path, and the bucket comes from the stored row), so a token
gains no reach beyond it. Tests prove it, with keys such as `../other-bucket/x`, `/other/x`, `x?y`, `x#y`, `%2e%2e/x`:
every recorded request keeps the stored host, bucket and key.

**D4. The same path, in the same order.** Blank name `400`, ownership `404`, flag `403 FEATURE_OFF`, key and value rules
`400`, connector not configured `500` (as create), then save. Nothing is written before all pass. The merged config goes
through the rules create uses, minus the key: `GcsSourceConfigPayload.draftConfig` with `GcsConnectorDriver.validateConfig`,
and the S3 equivalents; these sit in `SourceConfigValidation` so create and edit call one function. `credentialId` and
`clientEmail` are copied from the stored source, never from a payload.

**D5. "Changed" is judged on the stored form.** The changed keys are those whose value differs between the stored config and
the validated new config, each written as a response payload. So `refreshMode: "same"` on a source without a mode, or a
format with spaces round it, changes nothing and reads nothing. No changed key means no read, as today.

**D6. The re-read is create's.** `CreateSourceEnvelope.build` gains the `previous` parameter its REST and SQL siblings
have, and the edit calls it once with the vendor's driver. That is one inference: the requests create makes. A failed read
follows the existing rule (ruled during planning, see `ticket.md`): the edit stays saved, the previous columns are kept, and
`fetchError` says why. `rowCapNotice` comes from the read's own notice.

**D7. Code placement.** `SourceConfigEditService` (286 lines) gains the two drivers as constructor parameters and one
branch for both kinds; the object rules go to a new file beside it. No file passes 400 lines.

**D8. The form.** `EditSourceSettings` gets a third body for both kinds, built from `ObjectPathFields`, `FORMAT_OPTIONS` and
`IntegerField`. It shows bucket, region, endpoint and the key's identity (service account e-mail; "Stored" for S3) in the
read-only block the SQL form uses, with "Fixed when the source is created, because they decide where the stored key is used.
To change one, create a new source." Under the path it says that another path reads other files in the same bucket with the
stored key. `ObjectPathFields` takes the id prefix as a parameter value that differs from the Add source dialog's, since both
can be on the page. Only touched keys are sent. Choosing one file sends `objectMatch: null`, and also `refreshMode: null`
when a mode is stored, because the server refuses `newest` without a match.
`isShapingPatch` takes the source's kind, so a row-cap change asks for the re-read confirmation here and not on REST or SQL.

**D9. Previews follow the edit.** A preview shown on the source page stays from before the edit today, for REST and SQL too.
When a config edit is saved, with or without `fetchError`, the page's preview goes back to its empty state and an answer
still on its way is dropped; the user presses Preview again, so the edit itself costs no second read. The pipeline editor's
kept sample of that source (`sourceSamplesSlice`) is removed too, so the next opened editor reads it as after a page reload.
Both apply to all four kinds: one path. A rename drops nothing.

**D10. Pipelines** follow through what exists: the confirmation names how many read the source; a run reads the new
config; `analyze` names a step whose column is gone. Nothing is deleted. A test per vendor kind shows a run on the new cap
and file, and one shows what analyze and the run say for a missing column. Found during the build: a run on a missing column
succeeds without saying so, for every source kind already before this change. Ruled enough here (`ticket.md`); HEL-2322.

**D11. Texts.** After this change "lower the source's row cap" and "match fewer objects" can be followed. The BigQuery
texts (`SourceReadLimits.BigQueryTotalMessage`, `BigQueryPageMessage`) and Snowflake's (`SnowflakeMessages.TotalMessage`,
`ReplyMessage`) say that a saved source can't be changed and a new one is needed; `isLimitError` must still know them.
`SourceReadLimits.scala` stays at 400 lines or fewer. Every other text a `gcs`, `s3`, `bigquery`, `snowflake` or Sheets
source can answer is listed in `messages.md` in this change with what the user can do about it; a text advising the
impossible is corrected in wording only. "Check the region" stays: it can be checked, and D2 and D8 say how to change it.

**D12. Contracts in the same change:** `patch-data-source-request.schema.json`, the `gcs`/`s3`/row-cap lines of the API
contract skill ("No config edit for these kinds" goes), the connectors README, helio-mcp's schema and description (under the
4,096-character cap).

## Risks / Trade-offs

- [A mistyped path is saved and the next run fails] → the same as REST; the form stays open with the read's error.
- [A raised cap makes a large file slower to read on every run] → the ceiling (25,000), 15 s deadline and memory limits are
  unchanged.
- [Two edits at once: the last write wins] → as today for REST and SQL; the bucket and key can't change either way.
- [No live bucket here] → in-process fakes only, said in the PR.

## Migration Plan

None: the stored config format is unchanged, and the flags stay off. Reverting the code leaves edited sources readable.

## Planner Notes

- Self-approved: D5, D9's sample removal, and doing the message sweep as a table.
- No browser test is planned: jest covers the form and the panel, backend specs cover the rest. Review still looks at the
  running app in both themes and at 1280 and 390 px.
- HEL-2275's branch touches neither the edit service nor the edit form.
