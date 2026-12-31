# New texts (approved by the owner on 2026-12-31, relayed by the driver; a text added or changed later is marked)

`{...}` is filled in. The existing words "Stored rows", "Rows stored" and "older rows have been dropped" are reused as they are.

## Form "Add source" and "Edit settings" of a SQL source

| Where | Text |
| --- | --- |
| Label of the choice | Rows to read |
| Choice 1 (chosen at first) | All rows |
| Choice 2 | Only new rows |
| Hint for choice 1 | Each run reads the whole query again. |
| Hint for choice 2 | Each run reads the rows added since the last one and keeps them in Helio. |
| Label of the column select | Column that shows which rows are new |
| Select before the columns are known, "Add source" | Infer the schema first |
| Select before the columns are known, "Edit settings" (corrected, see below) | Refresh the source first |
| Row cap hint, "Edit settings", with "Only new rows" (corrected, see below) | Most rows one run reads from your database, at most 10,000. Leave empty for the default. |
| Hint under the select | Choose a date, a time stamp or a number that grows with every new row. It must never be empty. |
| Limits note | Keeps the newest rows, up to 10,000; fewer when the rows are large. The first run reads the newest rows, up to the row cap. Older rows are never read. |
| Late-rows note | A row saved later with an older value is not read, and a row deleted in your database stays here. A row that changes is not updated here: if its column value grows too, it is added again as a new row. |
| MySQL only | Runs read the query in UTC, so their time stamps are shown in UTC. |

## Edit settings, when rows are stored

| Where | Text |
| --- | --- |
| Question when the query changed | What should happen to the {n} stored rows? |
| Option, chosen at first | Keep them and go on from the last value |
| Option | Remove them and start over |
| Confirmation, other column | Track another column? The {n} stored rows are removed, and the next run starts over with the newest rows. |
| Confirmation, back to all rows | Read all rows again? The {n} stored rows are removed. Rows that no longer exist in your database can't be brought back. |
| Button | Remove and save |
| Confirmation of a new query that keeps the rows (corrected, see below) | Changing this re-reads the source and adds new columns to its list. |

## Source page, group "Stored rows"

| Where | Text |
| --- | --- |
| Line 1 | Only new rows · Rows stored: {n} |
| Line 2 | New rows are found by "{column}". Last value: {value}. |
| Line 3 | Last read: {time} |
| Before the first sync, or nothing found yet | Nothing is stored yet. The next run reads the newest rows. |
| More waiting | More new rows are waiting. The next run reads them. |
| First sync did not read everything | Older rows were not read. |
| Button | Start over |
| Confirmation | Start over? The {n} stored rows are removed, and the next run reads the newest rows again. Rows that no longer exist in your database can't be brought back. |
| Failure | Failed to start over. / Failed to read the stored rows. |

## Refusals when saving, and failures of a run or refresh

| Case | Text |
| --- | --- |
| No column chosen | Choose the column that shows which rows are new |
| Column without the mode | cursorColumn needs syncMode "incremental" |
| LIMIT, FETCH or OFFSET | Remove LIMIT, OFFSET or FETCH from the end of the query: it would hide new rows. Use the row cap instead |
| Not a plain SELECT | Reading only new rows needs a query that starts with SELECT or WITH |
| Column missing | The query has no column "{column}". Choose another column or change the query |
| Two columns of one name | The query returns two columns with the same name. Give one of them another name with AS |
| Unbalanced parentheses | The parentheses of the query don't match |
| Type not allowed | "{column}" can't show which rows are new: choose a date, a time stamp or a whole or decimal number column |
| Type changed | "{column}" changed its type. Start over on the source's page, or choose another column |
| Null values | "{column}" is empty in some rows, so new rows can't be found by it. Leave those rows out in the query, or choose another column |
| NaN or infinity | "{column}" holds infinity or NaN, so no later row can be newer. Leave those rows out in the query |
| Too many rows with one value | More than {n} rows have (at 1: row has) the same value in "{column}". Raise the row cap or choose a more exact column (at 10,000 only: Choose a more exact column) |
| Value that can't be stored | A row holds a character that can't be stored (U+0000 or half of a character pair) |
| Too many columns, or too long names, over all stored rows | The stored rows and the new ones together have too many columns or too long column names. Start over, or return fewer columns |
| Rows would be removed | This change removes the {n} stored rows. Send clearStoredRows: true to confirm |
| Changed meanwhile | This source changed while it was being read; try again (HEL-2330's text) |
| `clearStoredRows` without a change of query, column or mode (API only, added while building) | clearStoredRows goes with a change of query, cursorColumn or syncMode |
| `clearStoredRows` on another kind of source (API only, added while building) | clearStoredRows is only for a SQL source |

A run puts `Source "{name}": ` in front, as for other limits.

## Corrected after the approval (owner: "Correct all five", 2026-12-31)

The last five rows are the singular forms, added after the approval and before this correction.

| Where | Old wording | New wording |
| --- | --- | --- |
| Row cap hint, "Edit settings", with "Only new rows" | Most rows a run reads from this source (1 to 25000). Leave empty for the default. | Most rows one run reads from your database, at most 10,000. Leave empty for the default. |
| Column select with no known column, "Edit settings" | Infer the schema first | Refresh the source first |
| Source page, nothing stored | Nothing is stored yet. The next run or refresh reads the newest rows. | Nothing is stored yet. The next run reads the newest rows. |
| Confirmation of a new query that keeps the rows | Changing this re-reads the source and re-detects its column types. | Changing this re-reads the source and adds new columns to its list. |
| Too many rows with one value, row cap 1 | More than 1 rows have the same value in "{column}". | More than 1 row has the same value in "{column}". |
| Question when the query changed, one row | What should happen to the 1 stored rows? | What should happen to the 1 stored row? |
| Confirmation, other column, one row | Track another column? The 1 stored rows are removed, and the next run starts over with the newest rows. | Track another column? The 1 stored row is removed, and the next run starts over with the newest rows. |
| Confirmation, back to all rows, one row | Read all rows again? The 1 stored rows are removed. Rows that no longer exist in your database can't be brought back. | Read all rows again? The 1 stored row is removed. Rows that no longer exist in your database can't be brought back. |
| Confirmation, start over, one row | Start over? The 1 stored rows are removed, and the next run reads the newest rows again. Rows that no longer exist in your database can't be brought back. | Start over? The 1 stored row is removed, and the next run reads the newest rows again. Rows that no longer exist in your database can't be brought back. |
| Rows would be removed (API), one row | This change removes the 1 stored rows. Send clearStoredRows: true to confirm | This change removes the 1 stored row. Send clearStoredRows: true to confirm |

## Notice on a run

Source "{name}" has more new rows than one run reads. The next run reads on from there.
