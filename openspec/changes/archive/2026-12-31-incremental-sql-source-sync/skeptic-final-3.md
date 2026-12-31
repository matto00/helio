## Skeptic Report — final gate (round 0, skeptic-final-3.md)

Reviewed: `9a284c99fb6fe8eea46aa98a23cdbbca52a51520` against `8b8e81df2a3cd93cd2851e53149d52e78d69dbe2` (`origin/main`, resolved live). Its code is that of `8cee1a9dd`.

### What I ran

- `EditSourceSettingsSqlSync` and `SqlStoredRowsPanel` (jest): 28 passed, 0 failed, exit 0.
- The running app with my own Playwright script, seeded rows in `helio_hel2279`, 1280 and 390 px. After each case I read rows and settings from the database. No page errors. Servers stopped, both ports free.

Not run by me, by the orchestrator's instruction: the backend suites, lint, types, format, `run-gate.sh --spot-check`. I ran no new deliberate fault.

### Every way the edit form can remove rows or move mode or column

`clearStoredRows: true` leaves the form at two places only: the button "Remove and save", and "Save and re-read" while the question about the rows is on screen with "Remove them" checked.

| Way | What the user saw and agreed to | Result |
| --- | --- | --- |
| Another column, rows stored | "Track another column? The 5 stored rows are removed, ...", focus on "Back to editing"; Escape kept the 5 rows | removed only after "Remove and save" |
| Back to all rows, with a changed query and "Remove them" chosen before | "Read all rows again? The 5 stored rows are removed. ..."; the query question is gone | removed, both settings saved |
| New query, "Keep them" | the question with the number, Keep checked first | no `clearStoredRows` sent; rows stay |
| New query, "Remove them" | the question with the number, Remove checked | removed |
| Choice, query, mode or column changed under a confirmation or during the count | the confirmation closes, or the save ends | nothing sent (jest, evaluation 4) |
| Another column, nothing stored at Save, 7 rows arrive before the click | no removal question, so no agreement | sent without `clearStoredRows`; `409`, 7 rows stay; the next Save asks with 7 |
| All rows and back to only new rows | the plain confirmation | no `clearStoredRows`; 5 rows stay |
| Another tab moved the column, this form reloads its list, only the query is edited here | "Track another column? The 5 stored rows are removed, ..." | says that rows go; backing out keeps them |
| Rows cannot be counted | the error | nothing sent (jest) |
| Remove saved but unreadable, form still open, 7 new rows, source renamed, query edited again | the question with 7, **Remove still checked** | the 7 rows go (note 1) |

The server is a second guard. It counts under the source lock, refuses a change of column or mode with rows stored unless told, compares the whole stored config with the one the edit was decided on, and refuses `clearStoredRows` without a change.

### "Start over" on the page

- The count is read again before it asks. A double click on the button only opens the question. Cancel keeps the rows.
- The panel is keyed by source: with the question open for one source and another then chosen, the question is gone and both sources keep their rows.
- With the form's Remove question open: after "Start over", Save sends no `clearStoredRows`.
- Owner only, one transaction under the source lock.

### The other commit since final review 2

- **The 403 entry is true.** `SqlSettingsEdit.write` has one caller, `editedSql`, reached only after `findByIdOwned`; a stranger and an absent id get the same `404`. The new route test compares the two answers.
- **The count on Save** reads the state again for a changed query. A question that comes up this way is set to Keep.

### The rest of the change

I read the sync, its write, the clearing, the settings write and the row selection again, looking for lost, doubled or skipped rows.

- Rows, last value and version are written in one transaction, after the settings and the version are compared under the lock.
- Only rows at the last value are taken out, and only when rows were read at it. A read cut inside one value is refused or completed.
- `clearSqlRows` has two callers: the settings write and "Start over".

Main backend code has not changed since final review 2. Its table of criteria still holds: each criterion has the code and the test it names. The owner's decisions are met, with the small gap of note 1 in decision 3.

### Verdict: CONFIRM

### Non-blocking notes

1. **"Remove them" can be preselected for a second edit in the same open form** (first table, last row; `a.png`).
   - It needs a save with Remove whose column read failed, then new rows, then a reload of the source list while the form is open.
   - It does not block: the question, the number and the checked choice are on screen. The first save had just cleared everything, so the rows at stake were read minutes ago by the same open form's source, and a fresh start reads the newest rows again.
   - It still departs from "keeping the rows is preselected". Fix in one line: set the choice back to Keep where `send` calls `form.rebase`.
2. With "Remove them" the last confirmation says only "Changing this re-reads the source and re-detects its column types." On a phone the choice is then out of view (`l.png`). Saying there that the rows are removed would be better; it is a new text, so the owner's call.
3. When "Start over" succeeds but the state cannot be read afterwards, the page says "Failed to start over." and still shows the old number. The rows are gone.
4. In the case of the `409`, the form shows the API's text "Send clearStoredRows: true to confirm". Pressing Save again asks properly.
5. MySQL 8 is seen first in CI, as known. Squash before the push, as planned.

Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-2279/evidence/.concertino/scratch/HEL-2279/skeptic-final-3/` (`look.cjs`, `look.txt`, `look2.txt`, `look3.txt`, `check.txt`, `a.png`, `l.png`). In `look.txt` the "all rows" case ended in a `429` from the rate limit; `look2.txt` has its repeat, which passed.
