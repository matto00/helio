# HEL-2279: Incremental sync for SQL sources: read only rows beyond a cursor column

## Description

Part 2 of HEL-606, split on 2026-12-26. HEL-606 delivers the `replace` / `incremental` setting, the row store, the row cap and the "older rows were dropped" notice, for webhook sources. This ticket uses them for SQL sources.

Scope:

* The user picks a cursor column, such as a timestamp or a growing id. A sync reads only rows at or beyond the stored cursor value and adds them.
* The user's query is wrapped, and the cursor value is a bound parameter. The read-only guard, the row cap and both dialects still hold.
* A small migration for the stored cursor value.

Design direction from HEL-606's lane, to be judged: pulled rows go into the same store as webhook deliveries. A real run or a refresh syncs first and then reads the stored rows.

## Acceptance Criteria

* The new rows and the new cursor value are saved together or not at all. A failed or cancelled sync changes nothing.
* Two syncs of one source at the same moment, also on two backend instances, neither add rows twice nor skip any.
* Rows that share the highest cursor value are not lost when more of them arrive later. Two rows that are really identical at that value are both kept.
* When one sync can't read everything, it reads in cursor order, so nothing is skipped for good.
* Previews, samples, column detection and connection tests never add rows or move the cursor.
* A cursor column that disappears, holds nulls or changes type gives a clear error, in a run too, and nothing moves.
* `replace` stays the default and works as today.

## Comment 2026-12-28 (owner decision, written by the driver agent)

Two more acceptance criteria, moved here from HEL-609:

* Re-syncing an overlapping window adds no duplicate rows, and the stored row count stays the same. A test runs a real SQL re-sync.
* The dedupe key defaults to the cursor column, or the plan says why another default is better.

Reuse HEL-609's key, its first-or-newest choice and its store check. Don't build a second one.

## Owner decisions, 2026-12-29 (form answers; written down by the driver)

1. Rows at the newest value: "Replace them (Recommended)". Stored rows with that value become what the database holds now. If one of those rows was deleted in the database, it disappears here too.
2. First sync of a large table: "Newest first (Recommended)". Older rows are never read, and the page says so. This changes the ticket's line that a sync always reads in order from the oldest: it holds from the second sync on.
3. Changed settings: "Ask before clearing (Recommended)". New query: the user chooses, and keeping the rows is preselected. Another tracked column, or back to full reads: rows are cleared after a confirmation that shows how many. A "Start over" button on the source page also clears them.
4. An editor's run of a shared pipeline may add rows to the owner's source: "Yes (Recommended)". The option said the PR is left open for the owner to merge, because it widens what an editor's run can do.
5. "Two, both before release (Recommended)": this ticket is part 1. The key columns with first or newest for SQL sources are part 2, a ticket of its own. No release until both are in.

Driver rulings, same day: text, uuid, float, boolean and time columns are refused as cursor with a clear text. MySQL is proved with a spec that starts a throwaway MySQL or MariaDB server where a server program exists, and that fails in CI if it is missing there; no new library without asking. The migration is V180.

## Owner decisions, 2026-12-31 (form answers, relayed by the driver)

1. The new texts: "Approve them (Recommended)".
2. When the database returns no row at the newest value, the stored ones stay: "Keep the stored rows (Recommended)".
