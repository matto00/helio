## Evaluation Report — EVAL_CYCLES=1 (evaluation-4.md)

Reviewed: `8cee1a9dd771bbd330327fd3afa63ef239899aa2` against `8b8e81df2a3cd93cd2851e53149d52e78d69dbe2` (`origin/main`, resolved live). New since evaluation 3: `8cee1a9dd` only, three frontend files and the change folder.

### Phase 1: Spec Review — PASS

Issues: none. With a new query, the form now saves the choice it shows (owner decision 3). Change request 1 of evaluation 3 is done.

### Phase 2: Code Review — PASS

Issues: none.

- **No copy is left.** `pending` holds only the patch. Whether rows go is read from the form at the click on "Save and re-read", and the sentence comes from the same value, so the two can't differ.
- **A change ends the save.** `rowsEdit` covers choice, query, mode and column. The check uses a counter, not the value, so a choice changed and changed back still ends a save that is being counted.
- **The removal question** still sends `true` by itself. That is right: its label names the rows that go, and any change of column, mode or query closes it.
- **Other source types are unchanged.** For them `rowsEdit` is always the empty string, so the new effect runs only when the form opens. The patch, the sentence and the request are the same as before.
- **SQL sources that read all rows** gain one thing: a query edited under the open confirmation closes it, so the old text is no longer saved.
- The four new jest cases were red first (`red-16.txt`: 4 failed, 14 passed).

I ran no jest, lint or type check, by the orchestrator's instruction: they ran on this commit.

### Phase 3: UI Review — PASS

Issues: none. Own Playwright script, seeded rows in `helio_hel2279`, 1280 px, and 390 px for the last case. After each case I read the stored rows from the database.

| Case | Result |
| --- | --- |
| Remove, Save, back to Keep under the confirmation (deleted 5 rows before) | confirmation closes; the next save says "adds new columns"; 5 rows kept |
| The same while the state is read (deleted 5 rows before) | no confirmation, Save is available again; 5 rows kept |
| Keep, Remove, Keep again during the read | the save ends; 5 rows kept |
| Remove, refused by the server with `400`, then Keep and a corrected query | 5 rows kept both times |
| Remove, form closed during the read and opened again | the old save is gone, Keep is preselected; 5 rows kept |
| Remove, saved but unreadable, form stays; 7 new rows arrive; another query | the question appears on Save with Keep checked; 7 rows kept |
| Removal question open while another tab switches to the same column | `400`, nothing removed; 5 rows kept |
| "All rows" source, query edited under the confirmation | the new text is saved |
| Phone, quick double click on Save | only the confirmation opens, nothing is sent |

I found no third way to delete rows with "Keep them" selected. No page errors. Servers stopped, both ports free.

Evidence, in `/home/matt/Development/helio/.concertino/runs/HEL-2279/evidence/.concertino/scratch/HEL-2279/eval-4/`: `look.cjs`, `look.txt`.

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

1. In the case of the other tab, the form shows the API's text "clearStoredRows goes with a change of query, cursorColumn or syncMode". It is rare and nothing is lost, but the wording is not for a user of the form.
