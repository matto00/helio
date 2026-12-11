# HEL-2047 D5 measurements: does any sort need an index?

Lane-private DB `helio_hel2047` (Postgres 18-class local server; `V91__audit_events.sql` applied by `psql -f`, so the table
and `idx_audit_events_actor_created (actor_user_id, created_at)` are exactly the production shapes). Data: 250,000 rows,
`ANALYZE`d. One "heavy" user with 50,000 events (20% of the table) and 200 other users with 1,000 events each (200,000
rows), all four sources, six actions (one unmapped), three resource types, resource_id null for 1 row in 5, token id for 1
in 7. Queries are the ORDER BY the code generates (`AuditEventOrdering`) with the real label CASE (40 actions, 4 actors),
`WHERE actor_user_id = <user>` (RLS adds an equal predicate), `LIMIT 50`, `EXPLAIN (ANALYZE)`, three runs each (the
`Execution Time` values below are the three runs). Only the lane DB was used; it holds no data of any other ticket.

## Execution time, ms (three runs)

| user (rows)          | offset | createdAt desc   | action asc            | resource desc         | actor asc             | source desc           |
| -------------------- | ------ | ---------------- | --------------------- | --------------------- | --------------------- | --------------------- |
| typical (1,000)      | 0      | 0.24 / 0.18 / 0.18 | 3.1 / 2.6 / 2.7     | 2.6 / 2.7 / 2.6       | 2.9 / 2.5 / 2.4       | 2.1 / 2.2 / 2.7       |
| typical (1,000)      | 950    | 2.3 / 1.8 / 2.2  | 3.1 / 3.8 / 3.9       | 3.4 / 3.3 / 4.2       | 3.8 / 3.2 / 3.2       | 2.8 / 2.8 / 3.0       |
| heavy (50,000)       | 0      | 0.08 / 0.08 / 0.08 | 16.9 / 16.9 / 18.4  | 12.9 / 13.4 / 16.6    | 15.0 / 15.4 / 15.1    | 11.6 / 12.3 / 14.7    |
| heavy (50,000)       | 49,950 | 20.6 / 19.3 / 19.9 | 51.1 / 52.4 / 45.2  | 33.4 / 32.8 / 39.3    | 36.1 / 37.6 / 34.3    | 32.1 / 32.4 / 34.0    |

## Plans

- Default sort (`created_at DESC`): `Index Scan Backward using idx_audit_events_actor_created` + incremental sort on the id
  tiebreak, 14 buffers for page 1 at 50,000 rows (unchanged from today; this is the pre-existing query shape).
- Every other sort, typical user (1,000 rows): bitmap index scan on `idx_audit_events_actor_created` (1,020 buffers), then a
  top-N heapsort. A sort by a computed label or by `source`/`resource` can never be served by an index ordering anyway: the
  whole owner set has to be read and sorted, which the actor index already confines to that owner's rows.
- Heavy user (50,000 rows = 20% of the table): the planner chooses a parallel seq scan of the whole table (3,766 buffers,
  including other users' rows) over the index, because 20% selectivity is cheaper by seq scan. Even so the worst page 1 is
  ~18 ms and the worst possible page (the last page of the heaviest sort, `action asc` at offset 49,950) ~52 ms.

## Decision

No migration. The existing `(actor_user_id, created_at)` index already bounds a typical owner's read to their own rows
(about 1,000 rows: 2-4 ms for every sort and page). An index COULD serve the sorts: `source` and `resource` could take a plain
composite index, and the action and actor sorts an expression index on
`(actor_user_id, (<the label CASE>) COLLATE "C", created_at DESC, id DESC)`. The trade-off is that such an expression index
hard-codes the label map into a migration, so every new action label would need a new migration (and the server's label
CASE would have to match the index expression exactly or the index goes unused). That cost, for a gain that appears only on
the deepest pages of an unusually large owner, is why no index is added.

The worst case (an owner holding 20% of a 250,000-row table, `action asc`, last page, offset 49,950) measured 45-52 ms here
(parallel seq scan). The evaluator's independent re-measure of the same case on a non-parallel temp table was about 80 ms,
with an on-disk external merge (6.7 MB). So D5's ~50 ms line is exceeded only on the deepest pages of a 50,000-event owner;
this is accepted under D5's "add a migration only if" wording (a necessary condition, not a mandate). Revisit with a
per-owner row-count bound or a sort-key column only if a real owner approaches that size.
No `V*` migration number was claimed.
