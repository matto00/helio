## Skeptic Report — final gate (round 0, skeptic-final-2.md)

Reviewed: `2e61a76fc917b4604b1fcf48b0be25c6fda1197d` against `8b8e81df2a3cd93cd2851e53149d52e78d69dbe2` (`origin/main`, resolved live). Its code is that of the merge `127262d82`; the two commits after it only touch `openspec/`.

### What I ran

- `SqlSyncServiceRaceSpec`, `SqlSyncMySqlSpec` (a real MariaDB server), `V180SqlSyncStateNonSuperuserSpec`, `SqlSyncSettingsRoutesSpec`: 36 tests, 0 failed, 0 canceled, exit 0.
- The running app with my own Playwright script on three seeded sources in `helio_hel2279`. Servers stopped, both ports free.

Not run by me, by the orchestrator's instruction: lint, types, format, jest, the other backend suites, `run-gate.sh --spot-check`. I read the merge run's log: 77 suites, 738 tests, 0 failed, 0 canceled. I ran no new deliberate fault; I read the committed ones. The full backend suite (task 6.2) is still to come.

### The merge with HEL-2320 (`appendRows`)

- **HEL-2320's rule is untouched.** The keyed branch is main's text. While a key column has never had a value, every row is added and no stored key is read.
- **Our rule is untouched.** Without a key and with rows to take out, the newest live rows leave through the same `store`, in the same order: columns merged, new rows inserted, old ones taken out, store trimmed. So a sync that replaces every stored row still keeps the columns' types.
- **The state is read once, under the source lock**, and handed on. A sync of several payloads calls `appendRows` once per payload, so each call reads the shape the one before it wrote.
- **The two rules cannot meet.** Only a sync passes `takeOutNewest`, and it always passes an empty policy.
- `keyColumnsWithValue` is part of `shape`: clearing empties it, a query edit copies it. HEL-2320 added no column that the clearing would miss.
- The new spec for the shape was shown red first.

### Rows, last value and columns together

I followed one sync through `writeSqlSync`: lock, settings compared, `sync_version` compared, rows and columns, then last value, count and version, all in one transaction. A column refusal rolls it back. I looked for a lost, doubled or skipped row in these cases and found none:

- a group of equal values cut by the row cap: the next sync reads it again from its start and replaces it;
- the extra row past the store's limit: it has a payload of its own;
- a store trimmed into the group at the last value: the count is capped to what is stored;
- a purge at the source: the stored rows stay;
- a lost race, a second loss, and a "start over" during a read;
- a query edit that keeps the rows, also when its result has other columns.

### Acceptance criteria and owner decisions

| Criterion | Code | Test that fails without it |
| --- | --- | --- |
| Rows and last value together | `writeSqlSync`, `applySync` | "save nothing when its write fails"; "write nothing at all when the columns pass a limit part of the way through" |
| Two syncs, two backends | lock and `sync_version`; one retry | both two-backend cases in the race spec |
| Rows at the highest value | `readAtLast`, `cursor_rows`, digest | "replace the rows at the last value"; "keep two identical rows" |
| Nothing skipped in a bounded read | `SqlSyncSelection` | `SqlSyncSelectionSpec`; "say that more rows are waiting" |
| Looking never writes | `sync` is called by a real run and the owner's refresh only | "looking at a source ..." over the route tree |
| Missing, null or changed column | the first two statements of every sync | the run's `422` with the state unchanged |
| `replace` as today | absent keys, unchanged branches, hooks that do nothing by default | `SqlSyncConfigSpec` |
| Overlap adds nothing | same rows at the last value: no payload is written | "write no payload when the rows ... in any order" |
| Newest first | descending first read, `older_rows_unread` | "a first sync" cases |
| Ask before clearing | `409` with the number counted under the lock; the form asks | `SqlSyncSettingsRoutesSpec`, `EditSourceSettingsSqlSync.test.tsx` |
| Editor's run may add rows | the write runs as the source's owner | "by an editor of the pipeline ...", under real row-level security |
| Purge keeps the stored rows | nothing is taken out unless rows were read at the last value | "keep the stored rows when the database has none ..." |

### Access

- State, "start over" and settings name the owner in the query and run in the owner's RLS context; an editor gets `404`.
- The token rule for TLS is one function. It runs on the source as read, before the check connects, then on the locked row, and in `update`.
- `update` now locks a SQL source's row for every caller, and cannot change mode, column or an incremental source's query.

### The five texts and the evaluator's open suggestion

The five texts match `texts.md` and are true where they stand. I looked at the edit form in dark at 390 px (rows kept) and in light at 1280 px: it fits the page, no sideways scrolling.

I reproduced both cases of the suggestion:

| Case | Question shown | Confirmation | Result in the database |
| --- | --- | --- | --- |
| Rows arrive after the form opened | no | old sentence | new query saved, 5 rows, last value and columns kept |
| The state cannot be read (`500`) | no | old sentence | the same |

**This is a follow-up, not a blocker.** The edit does what the preselected answer does, nothing is removed, and "Start over" stays available. Only the sentence is wrong and the choice is missing. The fix is small: read the count again on Save, as is already done before a removal.

Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-2279/evidence/.concertino/scratch/HEL-2279/skeptic-final-2/` (`check.txt`, `look.txt`, `keep.png`, `late.png`).

### Verdict: CONFIRM

It holds for this commit, with the full backend suite still to pass.

### Non-blocking notes

- Read the MySQL spec's result first in CI: MySQL 8 is seen there for the first time.
- `127262d82` holds a large log that the next commit removes: squash before the push, as planned.
