## Skeptic Report — final gate (round 0, skeptic-final-1.md)

Reviewed: `e828438b7f3fefaa422f8c0f9d3114b71509eb27` against `af938f13137316de97321c4841cffbea70cabbbb` (`origin/main`, resolved live).

### What I ran

- `SqlSyncServiceSpec`, `DataSourceSqlSyncSpec`, `SqlSyncRunSpec`: 40 tests, 0 failed, exit 0 (the evaluator had re-run three other suites).
- `run-gate.sh --spot-check` (main checkout's copy): `SPOT-CHECK PASS build`.
- The running app with my own Playwright script, on seeded rows in `helio_hel2279`: source page, edit form, add form, light and dark, 1280 and 390 px. Servers stopped afterwards, both ports free.

Not run by me: lint, types, format, jest, the other targeted backend suites. I rely on the earlier reports for those. The full backend suite is still to come (task 6.2). No sync was made from the browser against a live database: the egress guard refuses loopback.

### Acceptance criteria and owner decisions

| Criterion | Code | Test that fails without it |
| --- | --- | --- |
| Rows and cursor together or not at all | `writeSqlSync`: one transaction under `lockSource`; a column refusal rolls back through `Undo` | "save nothing when its write fails" (trigger on the state row), "write nothing at all when the columns pass a limit part of the way through", killed connection |
| Two syncs, two backends | `sync_version` compared under the lock; one retry, then the store only if it has synced | both "two backends" tests; shown red without the lock and without the version check |
| Rows at the highest value | the rows at V are read again and replace `cursor_rows` newest ones | "a changed one once, identical ones both, and nothing twice" |
| Bounded read, nothing skipped | `SqlSyncSelection`: oldest n upward; row n+1 kept when n share a value; refusal when n+1 share one | catching up, value that fills a read, row cap 1, store limit exact |
| Looking never writes | `sync` has two callers: a real run (`!isDry`) and the owner's refresh; the engine only reads | both "looking at a source" tests over the route tree; shown red with the sync called on dry runs |
| Missing, null or changed column | probe statements a and b on every sync | "be refused with its own text", and the run's `422` with the state unchanged |
| `replace` as today | new `SqlRowReader` hooks default to nothing; `appendRows` with 0 rows to take out keeps the old branch; absent keys round-trip byte for byte | `SqlSyncConfigSpec`; "still write the query of a `replace` source" |
| Overlapping window adds nothing; the key defaults to the cursor column | digest over the rows at V; D6 says why it is the group and not one row | "write no payload when ... in any order"; "nothing twice" |
| Newest first | first sync `ORDER BY ... DESC`, `older_rows_unread` | "store the newest rows ... older ones were not read" |
| Ask before clearing | `409` with the number counted under the lock; the form asks with a fresh count; keep is preselected | `SqlSyncSettingsRoutesSpec`, `EditSourceSettingsSqlSync.test.tsx` |
| Editor's run may add rows | the write runs in the SOURCE owner's context | "by an editor of the pipeline ...", under real row-level security |
| Purge keeps the stored rows (Dec 31) | `takeOut` is 0 unless rows were read at V | service and store specs |

### What I tried to break, and could not

- **Losing or doubling rows.** I followed the window logic through its edges: a cut group at the last value, the extra row beyond the store limit (a payload of its own), a store trimmed into the group at V (`LEAST`), an empty later read, a query edit that keeps rows, a lowered row cap. Each ends in a complete re-read at V or a refusal.
- **Reusing a version number.** Clearing keeps the state row and raises the number, so an old read is not written after a start over plus a new first sync.
- **Removing data without the confirmation.** Every path that clears rows needs `clearStoredRows` or "Start over". The one exception is leftovers of an older backend on a switch to `incremental`, as designed. A whole-config write cannot change mode or column, nor the query of an incremental source. Host and database are fixed after creation, so the last value cannot meet another database.
- **Access.** State, start over and settings filter by owner in the query as well as by RLS; an editor gets `404`. The privileged store read is reached only behind a pipeline or source check.
- **Token and TLS.** One shared rule: on the source as read before the check connects, again on the locked row, and in `update`. `403` and the `409` race have specs.
- **Tests.** The committed fault runs fail in the tests they are meant to prove. No new browser test. No test that cannot fail found.

### UI

- Fits the rest of the app in both themes: the same groups, toggle, select, confirmation and buttons as the webhook source; tokens only. No sideways scrolling at 390 px, no page or console errors.
- The long time-stamp value wraps, and the choice about stored rows wraps inside its toggle on a phone.
- "All rows" with a changed query asked with the number, then removed the rows and saved both (checked in the database).
- The texts are true where they stand and match `texts.md`.

Sheets: `/home/matt/Development/helio/.concertino/runs/HEL-2279/evidence/.concertino/scratch/HEL-2279/skeptic-final-1/s1.png` to `s5.png`; test log `check.txt` beside them.

### Verdict: CONFIRM

It holds for this commit. The merge with HEL-2320 changes `appendRows`: `takeOutNewest`, the merge order (columns before take-out) and `run_armed` have to be looked at again after it.

### Non-blocking notes

- The page shows the last value as stored (`2026-12-31T08:00:00.123456Z`) next to "Last read" in local time. Exact, but the two formats side by side are easy to misread.
- With "Only new rows" the row-cap hint still says "1 to 25000", while a sync never reads more than 10,000. The note above it says so.
- MySQL 8 is seen first in CI: read that spec's result first.
