## Context

HEL-2316 gave `gcs` and `s3` sources a config edit: `ConfigMergePatch` (key allowlist and overlay), `ObjectSourceConfigEdit`
(create's rules, the credential copied from the stored source, changed keys judged on the stored form),
`SourceConfigEditService` (owner check, flag, one write, re-inference through `CreateSourceEnvelope`) and a form body in
`EditSourceSettings`. `bigquery` and `snowflake` get their flag check there and then a fixed `400`. Both are billed per read,
and `billed-source-reads` (HEL-2288) says that nothing reads such a source until a user asks.

## Goals / Non-Goals

**Goals:** the same edit path; no billed read caused by an edit alone; no change to the address, identity or bill a stored key
is tied to.

**Non-Goals:** changing what create, refresh or a run reads; entering a new key on an edit.

## Decisions

**D1. Keys.** One `EditKeys` value per case, with `fixedAdvice` "; create a new source" as for `gcs`/`s3`.

| Source | Editable | `null` refused | Fixed |
| --- | --- | --- | --- |
| BigQuery, reads a query | `query`, `rowCap` | `query` | `projectId`, `location`, `dataset`, `table`, `serviceAccountKey`, `clientEmail`, `hasServiceAccountKey` |
| BigQuery, reads a table | `table`, `rowCap` | `table` | the same, with `query` instead of `table` |
| Snowflake | `query`, `database`, `schema`, `rowCap` | `query` | `account`, `user`, `warehouse`, `role`, `privateKey`, `authMethod`, `hasPrivateKey`, `keyFingerprint` |

- Project and warehouse decide who pays; account, user and role decide where the key signs in and what it may do; location
  decides where a job runs. A table source was set up for one dataset, so its dataset stays, as a bucket does, and it can't
  become a query source, which could read everything the key can. `TablePattern` keeps `table` a plain name: no dot,
  backtick, colon, slash or `*`, so it can't name another dataset or project; it is also percent-encoded into the path.
- `database` and `schema` add no reach. Snowflake authorizes a query by the privileges of the primary role plus the user's
  active secondary roles; the current database is not an input, and a query can name any database itself. Helio sends `role`
  and never a secondary-role setting, so the user's `DEFAULT_SECONDARY_ROLES` applies; the stored user is fixed and the
  read-only checks refuse `USE`, so no edit changes it. `null` clears them; Snowflake then uses the user's default namespace.
  The one exception is a policy a customer writes on `CURRENT_DATABASE()` or `CURRENT_SCHEMA()`; create has the same freedom.

**D2. Who can edit, and what an edit can newly read.** Only the owner: `findByIdOwned` answers `404` to a stranger and every
grantee. Newly, whoever holds a full access token of the owner can make the stored key run any read-only query that its service
account, or its role with the user's default secondary roles, allows, at the owner's cost. A token can do that today with a saved
SQL source's `query` (HEL-1907), and the ticket asks for the API and helio-mcp, so tokens may edit. The limits stay the service
account or role, the read-only checks, BigQuery's 1 GiB cap (a server constant sent with every run, no config key) and the read
deadlines. The owner accepted this risk (decision 1, `ticket.md`). One table-driven route test pins
today's answers: session `200`, full token `200`, token limited to pipelines refused before the route. Helio has no read-only tokens.

**D3. Validation is create's.** `SourceConfigValidation` gains `bigQuery` and `snowflake` (draft config plus the driver's
`validateConfig`, which holds the read-only guard and the name checks). Create, infer, test and edit call them. Snowflake's create keeps
its order of checks (a missing `privateKey` before a bad config), so no create answer changes. A blank `query` or `table` in a patch is
refused by name ("query is required"), not with create's "either a query, or a dataset and a table". The generic body of
`ObjectSourceConfigEdit.apply` takes its keys as a parameter, so all four kinds share it; `credentialId`, `clientEmail` and
`keyFingerprint` are copied from the stored source, never from a payload.

**D4. BigQuery finds the columns for free.** A patch that names `query` or `table` is saved, then the driver describes the
source instead of reading it, also when the named value equals the stored one. That differs from `gcs` and `s3`, where the same value
reads nothing: a description is free, and it makes saving again a real repeat after a busy or slow BigQuery.
- A query: the dry run every read already starts with (`jobs.query`, `dryRun: true`). Its statement type and 1 GiB checks
  apply, and the columns come from the reply's `schema`. Google documents a dry run as not charged.
- A table: `tables.get`, which returns the schema and is not a query. `numRows`, when present, gives the row-cap notice.

Create's inference is not used, because it runs the query. Google's reference documents `schema` in a dry run for `jobs.insert`,
which its discovery document does not list under the read-only scope Helio requests, and says of `jobs.query` only "present
when the query completes successfully". So a reply without a schema is handled: the edit stays saved, the old columns stay and
`fetchError` says that BigQuery did not return the columns. Only a live account can show which it is; the PR says so. A wider
scope is not an option here. `rowCap` changes no column (BigQuery reports the columns) and sends nothing.

**D5. A Snowflake edit sends nothing to Snowflake.** `EXPLAIN` needs no running warehouse by Snowflake's documentation but
returns no column types, and the documented SQL API has no way to describe a statement without running it. The `LIMIT 0`
statement that create and refresh use may start the warehouse, at least 60 seconds billed. So the `PATCH` saves, keeps the old
columns and answers like a tuning edit (no `inferredSchema`, no `fetchError`). Reading the columns is a separate, explicit
request: the existing `POST /api/sources/:id/refresh`. In the app the confirmation says what it can cost, and "Save and re-read"
sends the `PATCH` and then the refresh. helio-mcp has no refresh tool: its description and the API contract say that the columns
stay old until a refresh and that the user can re-read them in the app (D6a). Alternative: treat a `PATCH` as the request to read; an agent's edit would then
start a warehouse unasked.

**D6. A failed column read** follows HEL-2316: the edit stays saved, the previous columns stay, and the form shows "Saved, but
the source could not be read: ...". After a failed column read of either kind the touched controls stay touched, so pressing Save and
confirming again really repeats it, as the busy, timeout and starting-warehouse messages advise. "Back to
editing" sends nothing and keeps everything typed, so nobody has to start a warehouse to leave the confirmation.

**D6a. "Re-read columns" in the edit form of both kinds** (owner decision 2, `ticket.md`). The way out of old columns, however they came
about: an agent's or API edit of a Snowflake query, a failed read, or a BigQuery dry run without columns. Saving again also still works
where D4 and D5 say so.
- A third button in the form's action row, for these two kinds only. Pressing it reads nothing: it opens the form's existing
  confirmation with the cost, "Re-read columns" and "Back to editing". Confirming calls the existing `POST /api/sources/:id/refresh`
  once, which reads with the saved settings: `LIMIT 0` on Snowflake; on BigQuery what create reads, at most 1 GiB billed.
- Cost sentences are data per kind and mode. Snowflake: it can start the warehouse. BigQuery, a query: it runs the query, and Google
  bills for it, at most 1 GiB. BigQuery, a table: it reads the table's description and first rows and runs no query.
- With typed, unsaved changes the button works too, and the confirmation says that it uses the saved settings. Nothing typed is lost.
- Success: the source list is fetched again and the form stays open and says that the columns were read (`role="status"`), or that none
  were found, because a refresh of a table without columns stores an empty list. The open tab may hold an older config than the one that
  was read (an agent edited the source meanwhile), so once the list is back every untouched control shows the stored value; touched ones
  keep what was typed. Failure: the form says that the old columns stay and why, with a fallback of its own, not "Failed to save".
- A re-read changes no setting, so it drops no preview and no sample (`billed-source-reads`). It does not report to
  `sourceReadFailures`, whose only listeners are the grant notices of other kinds.
- One column read at a time per source in the app. A small slice, cleared on sign-out, holds per source "running" and the last outcome.
  It covers, for these two kinds: "Re-read columns", a confirmed save from the moment it is sent until its read ends (the `PATCH` with
  BigQuery's dry run included), and "Refresh source" in `EmptySchemaAffordance`, which shows under the open form when a source has no
  columns. While it is set all three are disabled and the running one says so, also in a form that was closed and opened again; that
  form then shows how the read ended. Other kinds' "Refresh source" stays as it is: their reads are free. The confirmation ignores the
  second press of a double-click, and focus stays on the button (`aria-disabled`, as `SampleReadButton`).
- The kept outcome is shown until the user changes a control, starts another save or read, or closes a form that has shown it. A
  confirmed save that is refused (`400`, `403`) also ends the running state; a form opened again then says that the settings were not saved.
- After a failed read, and after a confirmed save that ends with a `5xx` or no answer, the source list is fetched again too, so the form shows the stored query above the error.
  A failed list fetch keeps the page as it is: the loaded list and its status stay, so the open form and what was typed stay. The one
  source read or saved is then replaced in the list by the server's own answer (the refresh's, or the `PATCH`'s when no refresh worked), so
  the page still shows what was saved and read; nothing is put in without a successful answer, after sign-out, or for a source that has left.
- "Unsaved changes" means that a typed value differs from the stored one, not that a control was touched.
- A save that ends after its form is gone must not close another source's form (a Snowflake read can take 15 s): the form of these two
  kinds calls `onClose` only while it is on the page. Other kinds call it as before: their forms do not follow the stored values, so one
  opened again during a save must close.
- A failed re-read on a source without columns says only that the source could not be read, and why.
- A confirmed save of these two kinds that ends with a `5xx` after its form was closed: the form opened again shows the server's text as
  it is. Without any answer it says that it is not known whether the settings were saved.
- Texts that said there was no such control now name it: the BigQuery "no columns" text, the helio-mcp description, the API contract and
  `docs/snowflake-sources.md`. The BigQuery text differs for a table without columns, where reading again finds none either.

**D7. The loaded sample.** The app drops the page's preview and the editor's sample after any saved config edit, whatever
the kind (HEL-2316, `sourceSampleDropped`). The source stays known as billed, so the editor offers to load and reads nothing.
An edit made elsewhere (another tab, a token) is not seen by an open tab until it reloads, as for `gcs` and `s3`.
`BilledSourceConfigEditRoutesSpec` keeps its list of billed kinds and now asserts, per kind, that the edit sends no billable
request; a jest case per billed kind asserts the drop.

**D8. A run in progress.** A run takes a source's settings once, when it loads that source's row; every request of that read uses
that one config, so a read never mixes two. An edit made after that applies to the next run. A root is loaded when the run starts;
a joined source when its step is reached, so an edit in between is used for the joined source only. This is how every kind works
today; a test pins that a query read in progress when the edit is saved finishes with the old query.

**D9. The form.** `EditSourceSettingsWarehouse.tsx` serves both kinds with HEL-2316's read-only block, reason and hint, the SQL
form's query control and the shared row-cap field. Pure logic goes to `editWarehouseSettings.ts`. A touched query, table,
database or schema control asks for confirmation; a row cap alone does not. The confirmation adds one sentence per kind on cost.
`billedKindGuard.test.ts` lists the new files with the reason: they shape a form, and the one read follows the user's confirmation.
`SourceDetailPanel.tsx` changes only through `isEditableSource`.

**D10. Texts.** The texts HEL-2316 reworded for these kinds advise the edit again, except where it is impossible (a view
in table mode needs a new source). A table source has no query, so its limit texts must also be true there. A run of either kind
can still end with "set the root selector" for too many columns: one more entry in `FileSourceMessages.queryWording`.
`SourceReadLimitClassificationSpec` asserts today's wording: replace it with the new wording, not a looser match. `messages.md` lists every new or changed text. Texts matched by prefix or value must still be recognised.

**D11. Contracts in the same change:** patch request schema, API contract skill, connectors README, `docs/snowflake-sources.md`,
helio-mcp schema, description (under its 4,096-character cap) and README.

## Risks / Trade-offs

- [A dry run may not return the columns] -> D4's handled case; checked with a live account before the flag goes on.
- [After an API or helio-mcp edit of a Snowflake query, analysis uses the old columns] -> said in the contract and the tool.
- [An edited query costs more on every run] -> BigQuery's 1 GiB cap and the deadlines stand; the add form states the costs.
- [A refresh still reading when the query is edited can store the old query's columns afterwards] -> true of every kind today; not changed.
- [Two edits at once: the last write wins] -> as today; the fixed settings can't change either way.

## Planner Notes

- No migration: the stored format is unchanged and the flags stay off. Self-approved: D3's sharing, D6's repeat, D9's file split.
- HEL-2258 (open) touches no config edit code, and an edit can't change a source's kind.
- Self-approved within the button's approval: it stays usable with unsaved changes, and says when the columns were read.
- The owner approved replacing three tests about billed reads (decision 3); successors are in `removed-tests.json`.
- No new browser test: jest covers the form, backend specs the rest. Review still looks at the running app.
