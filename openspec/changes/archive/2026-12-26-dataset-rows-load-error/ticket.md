# HEL-2286: The dataset grid says "This dataset has no rows yet" when its rows can't be loaded

## Description

Priority: Medium, Bug. Follow-up of HEL-2270.

When the request for a dataset's rows fails, the row grid shows "This dataset has no rows yet". A user can take that for
lost data and may start filling the dataset again. Found by the HEL-2270 lane.

One cause stays after HEL-2270: a dataset that already holds a number too large to read back can't be listed, and in the
app the user can only delete the whole source. By API or MCP, replacing all rows works.

## Acceptance criteria

- A failed load shows an error with a way to try again, following the error pattern in `DESIGN.md`, in both themes at
  1280 and 390 px.
- An empty dataset still shows the empty message.

## Scope (driver ruling, 2026-12-26)

- Only the two criteria above. The ticket's third one ("A row that can't be read is listed with a mark, so that the user
  can delete it in the grid. If that turns out large, split it off and say so.") changes the backend and depends on
  HEL-2270, which is not merged. It is split off; the driver files it, and the PR says so.
- Frontend only. No migration.
- To cover: first load fails; a further page fails (rows already shown stay); a retry works; a failure after a save or
  delete; an ended session (401) keeps its behaviour; switching to another dataset while a request runs; what the user
  can add or replace while the rows can't be loaded, so that nobody overwrites data they can't see.
- Look for the same mistake (a failed load shown as empty) in the sibling lists of the Data pages: fix one-line cases
  with the same cause, report the others.
