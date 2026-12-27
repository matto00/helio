## Context

`DatasetRowGrid.tsx` (321 lines) reads `state.datasetRows.bySource[sourceId]`. `fetchDatasetRowsPage.rejected` sets
`rowsStatus = "failed"` and `error`, and the grid renders neither: with `rows = []` it reaches
`emptyText="This dataset has no rows yet."`. The thunks reject with the serialized error, so the HTTP status is lost.
`fetchDatasetSchemaThunk.rejected` sets `schemaStatus = "failed"`, which nothing reads: grid and `DatasetSchemaEditor`
stay at "Loading…" / "Loading schema…". The shared pattern (spec `error-state-pattern`, DESIGN.md §7) is `InlineError
variant="banner"` with `kind`, `onRetry`, `retrying`; the sibling Preview and Deliveries sections of the same page use it.

A 401 dispatches `auth/clearAuth` in the axios interceptor before the thunk rejects; the slice is reset and the epoch
middleware drops the late lifecycle action (HEL-1634). Nothing here may run around that.

## Goals / Non-Goals

**Goals:** a failed load is never shown as an empty dataset, in the grid or the schema editor; Retry repeats what failed;
rows on screen stay; a saved row is never reported as not saved.
**Non-Goals:** marking unreadable rows; backend changes; changing `InlineError` or any shared component.

## Decisions

**D1. Load failures live in the slice, classified in the thunk.** `datasetRowsShared.ts` gains
`DatasetLoadError { kind: RequestErrorKind; reason: string | null; during: "load" | "next" | "prev" | "after-add" |
"after-conflict" }` and, per source, `rowsError`, `schemaError` (null by default), `rowsLoaded` (false until the first rows
answer) and the ids of the latest rows and schema request. Both fetch thunks and `refetchConflict` catch, classify with
the shared `classifyRequestError`, and `rejectWithValue`. `reason` is the server's message for a 4xx answer only: a 5xx
says "Internal server error", which adds nothing, and `err.message` is never shown. `fetchDatasetRowsPage` takes an optional
`during` argument (default `"load"`). The existing `error` field keeps its mutation use; row-load rejections stop
writing it.

Who writes what. Only `fetchDatasetRowsPage` sets the latest rows request id (in `pending`) and `rowsStatus`; only
`fetchDatasetSchemaThunk` does so for the schema. `refetchConflict` returns one row, not a page: it never sets an id or
`rowsStatus`, never supersedes a page request, and its rejection always writes `rowsError` (`after-conflict`). The settling
of the latest request always takes the status out of "loading". `rowsError` is one slot, the last failure wins.

**D2. One pure function makes the text** (`datasetLoadErrorText(error, subject)`, next to the slice types):
- load: "Failed to load this dataset's rows." / for a schema failure: "Failed to load this dataset's schema." In the grid,
  only while there is no schema at all: "Failed to load this dataset's schema, so its rows can't be shown."
- next / prev: "Failed to load the next page." / "Failed to load the previous page." (today's texts)
- after-add: "The row was added, but the rows couldn't be reloaded."
- after-conflict: "This row changed since you loaded it, so your change wasn't applied. Its current value couldn't be loaded."
- with a reason, the final full stop becomes ": <reason>".
- `forbidden`: "You don't have access to this dataset." `not-found`: "We couldn't find this dataset. It may have been
  deleted, or you may not have access to it." (spec `error-state-pattern`: no Retry, does not assert deletion.) After-add
  and after-conflict put their fact first even then: "The row was added." / "This row changed since you loaded it, so your
  change wasn't applied." followed by that text.

**D3. Rendering.** `loadError = rowsError ?? schemaError`, shown in one banner at the top. The first case that applies:

| Case | Shown |
| --- | --- |
| no schema, `schemaError` | banner (the "can't be shown" text) |
| no schema, no `schemaError` | "Loading…", as today, whatever the rows request did |
| rows on screen | banner if any `loadError`; toolbar and grid, editable |
| no rows, `rowsError` (= `rowsUnavailable`, also used by D7) | banner and toolbar, no grid |
| no rows, no `rowsError`, and `!rowsLoaded` or `rowsStatus` "loading" | banner if `schemaError`; "Loading…" |
| no rows, loaded, no `rowsError` | banner if `schemaError`; toolbar and grid with "This dataset has no rows yet." |

- So the empty text needs an answer from the server, and an empty dataset is unchanged.
- Rows on screen are what the server last answered, and every edit and delete carries `updatedAt`, so nothing unseen can be
  overwritten.
- A retry keeps the banner mounted with `retrying`: `rowsStatus === "loading"` for a `rowsError`, `schemaStatus ===
  "loading"` for a `schemaError`.
- `bannerError` (save and delete failures) stays as it is. The load banner is a second, separate slot; the pager handlers
  stop calling `setBannerError` for a failed page, so one failure still has one banner.

**D4. Retry repeats the failed request.** `next` runs `handleNext`, `prev` runs `handlePrev`, the others run
`handleRefresh`. `rowsError` is cleared only by the latest rows request's answer, `schemaError` likewise; `pending` keeps it.
After a successful Retry the button is gone, so focus goes to the active cell, or to "Add row" when there are no rows;
after a failed one it returns to Retry. Only when focus was left on `<body>`: never pull it from where the user moved it.
The schema editor does the same, with its "Add field" button as the target after success.

**D5. A late failure does not replace a newer answer.** For the two fetch thunks, a rejection whose request id is not the
latest for that source is ignored. A late success still writes its rows, as today, but touches neither the status nor the
error. State is per source, so an answer for dataset A never touches dataset B.

**D6. Adding a row.** `appendDatasetRow` rejects only when the POST fails. If the reload after it fails, the thunk fulfils
(the draft closes, so Save can't add the row twice) and the reload's own rejection has set `rowsError` (`after-add`). The
fulfilled reducer resets the cursor stack whenever page one (no cursor) arrives, in the same step as its rows, and a cursor
is pushed only after its page arrived (`dispatchIfSameSession`, as now). So an append, a schema save and coming back to a
dataset left on page 3 all show "Page 1" with page one. `resetCursorStack` goes away; Prev's pop is a no-op at length 1.

**D7. While no rows could be loaded, "Add row" can't be started** (`aria-disabled` plus the handler's guard, as that button
already works; Refresh and Retry stay). Appending never overwrites, but a user who believes the data is gone would
re-enter it. A draft that is already open stays open with its values and can be saved or cancelled. The app has no
"replace all rows" action, so nothing else is needed; row edit and delete need a row on screen.

**D8. Schema editor.** With no schema and `schemaError`: banner with Retry (`fetchDatasetSchemaThunk`). The row count is
known only when `rowsLoaded` and not `totalStale`. `totalStale` is set when the server has saved an added row and cleared
by the latest page request's next answer, so it holds whichever later requests fail or overtake the reload. Unknown:
removing an existing field asks first, with "This will permanently delete "<field>"'s data from every row. The number of
rows isn't known."; the required-without-default block is not predicted, the server's 409 decides, as it does today.
Known: unchanged. The last known count stays after a failed refresh that follows no added row.

**D9. `key={source.id}` on both components in `SourceDetailPanel.tsx`** (as `WebhookDeliverySection` there). Without it the
open draft, the save error and the schema editor's rows of dataset A stay when the user opens dataset B from the sidebar:
the editor seeds its rows only when they are null, so "Save schema" on B would send A's fields.

**D10. File length.** The paging, refresh and retry handlers move from `DatasetRowGrid.tsx` to
`useDatasetRowGridPaging.ts`. New tests go in new files; no file passes 400 lines.

## Risks / Trade-offs

- A schema failure alone gives two alerts, one in Schema and one in Rows, because the grid needs the schema. Accepted: each
  section says what it could not show, and either Retry fixes both.
- One `rowsError` slot: a page answer that arrives after a failed conflict re-read clears that message. Rare, accepted.
- `after-add` Retry reloads the page on screen, not the last page; the new row may be on another page. The text says
  that it was added.
- The toolbar's Refresh stays available for a 403 or 404. It is the user's own action, not an offered retry.

## Planner Notes

- Adopted from the design review: an `after-conflict` error for a row also clears when a later re-read, edit or delete of
  that row succeeds (the error carries the row id); the row count is unknown after an added row until a page is answered (`totalStale`, D8; a rule keyed on the `after-add`
  error was lost when a later load failed, evaluation-1); Retry for
  `next`/`prev` falls back to `handleRefresh` when there is no such page any more.
- Self-approved: D8 and D9 go beyond the literal ticket. D8 is the same cause (a failed load read as "empty") in the only
  other reader of this state; D9 is part of "switching to another dataset" and is two attributes.
- An emptied page of a longer dataset (all rows of page 1 deleted) also says "no rows yet". Different cause: reported to
  the driver as a follow-up, not changed here.
- Evidence of the premise: `.concertino/runs/HEL-2286/evidence/premise-validation.md` in the main checkout.
