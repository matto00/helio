## Evaluation Report — EVAL_CYCLES=0 (evaluation-2.md)

Reviewed: `c8a538f8e6765a3136e8a3194f5db75b32f51d88` against `8b8e81df2a3cd93cd2851e53149d52e78d69dbe2` (`origin/main`, resolved live).

New since the last review: `1ef03ddfb` (five texts) and `127262d82` (merge with HEL-2320). `c8a538f8e` only removes a log.

### Phase 1: Spec Review — PASS

Issues: none.

- The five corrections are in the code and on screen, word for word as in `texts.md`, in the edit form (both modes), its confirmation and the source page. The row cap 1 text is checked in `SqlSyncServiceSpec`.
- Nothing the first evaluation relied on has moved. Of the files this change touches, the merge altered only the five that both sides changed, one test file and `changed-files.md`. HEL-2320 added no migration, and V180 is still free on `origin/main`.
- Task 6.2 (the full backend suite) is open by the orchestrator's order. It is not a finding.

### Phase 2: Code Review — PASS

Issues: none blocking (see the suggestions).

**The merge.** I compared `DataSourceRowAppendOps.scala` with both parents.

- HEL-2320's rule: the keyed branch is identical to main's. While a key column has never had a value, `keepAll` adds every row and no stored key is read. The state is read once, under the lock.
- Our rule: with no key and rows to take out, the newest stored rows leave through the same `store`. Columns are merged and `holds` is read before the take-out. `run_armed` comes from the batch. The shape read once is passed on, so it is kept.
- The two rules can't meet: a SQL sync passes an empty `AppendPolicy`, and only the sync passes `takeOutNewest`.
- Other writers of the state row fit the new `keyColumnsWithValue`: `clearSqlRows` empties the whole shape, `saveSqlColumns` copies it. HEL-2320 added no column to `source_row_state`, so the clearing still names all of them.
- The other shared files (`DataSourceProtocol`, `StoredRows`, connectors README, API contract skill) hold both sides' edits. The README's rewritten lines on pulled syncs are true.
- The new shape test was shown red first (`red-13-merge-shape.txt`).

**The confirmation sentence**, path by path:

| Case | Sentence | True? |
| --- | --- | --- |
| New query, rows kept | adds new columns to its list | yes: `saveSqlColumns` merges |
| New query, rows removed | re-detects its column types | yes: the list is replaced |
| New query, nothing stored | re-detects its column types | yes: the list is replaced |
| Another column, or back to all rows, rows stored | its own question about removal | yes |
| The same, nothing stored | re-detects its column types | yes |
| New query, state could not be read, or rows stored after the form opened | re-detects its column types | no: rows are kept and columns merged (suggestion 1) |

The last case needs a failed request or a run while the form is open. No data is lost: I saved such an edit and all 5 rows were still stored. So it does not block.

The executor's two limits are real and small. A run can keep 10,001 rows when 10,000 share one value; the store still trims to its limit. "Adds new columns" does not say that a kept column's type can widen.

**What I ran**

- Backend spot check on this code: `DataSourceSqlSyncSpec`, `WebhookRowKeySpec`, `WebhookRowKeyEditSpec`, `WebhookDedupeRaceSpec`: 63 tests, 0 failed.
- I did not repeat lint, types, format, jest or the other backend suites, by the orchestrator's instruction. I read their logs instead: root jest 1452 and frontend jest 14782 passed, and 77 backend suites with 738 tests, 0 failed, none cancelled, the MariaDB spec included. No gate was recorded with `run-gate.sh`.

### Phase 3: UI Review — PASS

Issues: none.

Own Playwright script on its own browser, seeded rows in `helio_hel2279`, light theme, 1280 and 390 px. The only shot of the one-row question at 390 px is dark.

- "All rows" shows the old row cap hint, "Only new rows" the new one; it changes with the choice.
- With no known column the select says "Refresh the source first", and the page has a "Refresh source" button at that moment. With nothing stored and columns known there is no such button, and the page names only the run.
- No sideways scrolling and no page errors. Console errors were the `500` I injected for the unread state and `429`s from my own rapid page loads.
- Servers stopped, both ports free.

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

1. `useSqlStoredRows.ts` / `EditSourceSettings.tsx:205`: the sentence and the keep/remove question use the count from when the form read the state. If that read failed, or rows arrived since, neither appears although rows are kept. Reading the count again on Save, as `askAboutRows` already does for a removal, would close both cases.
2. The branch history still holds the 17 MB test log: `127262d82` adds it and `c8a538f8e` removes it. Squash before the first push, or it goes to the remote.
