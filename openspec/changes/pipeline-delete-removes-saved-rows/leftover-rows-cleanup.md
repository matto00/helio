# Rows left behind by earlier deletes: a count query and a cleanup proposal

Nothing in this change deletes these rows. The cleanup removes production data for good, so the owner decides and runs
it. It is a proposal in this document only: there is no script, job or migration.

A "leftover" row is a `node_snapshots` row whose `pipeline_id` names no pipeline.

## Run this count first (read-only)

```sql
BEGIN READ ONLY;
SET LOCAL ROLE helio_privileged;
SELECT current_user, rolbypassrls FROM pg_roles WHERE rolname = current_user;  -- must show t
SELECT count(*)                                                     AS leftover_rows,
       pg_size_pretty(coalesce(sum(pg_column_size(s.data)), 0))     AS leftover_row_data,
       count(DISTINCT s.pipeline_id)                                AS leftover_pipeline_ids,
       pg_size_pretty(pg_total_relation_size('node_snapshots'))     AS whole_table_with_indexes
  FROM node_snapshots s
 WHERE NOT EXISTS (SELECT 1 FROM pipelines p WHERE p.id = s.pipeline_id);
ROLLBACK;
```

`leftover_row_data` is the stored size of the rows' JSON only. Row headers and indexes come on top.

**Do not run the count without `SET LOCAL ROLE helio_privileged`.** As the plain `helio` role, FORCE ROW LEVEL SECURITY
hides every leftover row (the `node_snapshots` policy asks whether the caller can reach the pipeline, and there is none)
and the answer is 0. That is not good news; it is the query not seeing the rows. Measured on the lane database with
3,000,000 leftover rows present: the table-owning role counted 0, `helio_privileged` counted 3,000,000.

For the same reason a Flyway migration that deleted them would delete nothing unless it lifted FORCE first.

## The proposed cleanup

Only after the fix is deployed AND the old revision has stopped: an old instance that is still draining can leave new rows.

1. Run the count above and keep the result.
2. Take a database backup. The delete cannot be undone.
3. As `helio_privileged`, delete by leftover pipeline id, **100 ids per transaction**, committing each batch, until the
   count is 0. Each batch is:

   ```sql
   BEGIN;
   SET LOCAL ROLE helio_privileged;  -- without it the delete removes 0 rows and raises no error
   DELETE FROM node_snapshots
    WHERE pipeline_id IN (
      SELECT DISTINCT s.pipeline_id FROM node_snapshots s
       WHERE NOT EXISTS (SELECT 1 FROM pipelines p WHERE p.id = s.pipeline_id)
       LIMIT 100);
   COMMIT;
   ```

4. Run the count again. It must show 0.

Choosing the id list once and reusing it across batches (as measured below) avoids the repeated scan of the statement
above; with many leftover ids, do that.

## Measured (lane database, synthetic rows)

3,000,000 leftover rows under 3,000 ids (1,021 MB of JSON) beside 200,000 live rows; table with indexes 1,615 MB.
Raw output: `evidence/leftover-count-and-cleanup-timing.txt`.

| What                                             | Time                                              |
| ------------------------------------------------ | ------------------------------------------------- |
| The count query                                  | 1.5 s                                             |
| One `DELETE` of all leftovers, one transaction   | 2.2 s (rolled back after measuring)               |
| 100 ids per transaction, ids chosen once         | 30 batches, 2.5 s in all, slowest batch 136 ms    |
| A live pipeline's insert, read and delete during the uncommitted single delete | 2 ms, 6 ms, 0.4 ms |

The batched shape as measured chose the id list once. The `LIMIT 100` statement in step 3 was not timed.

**Locks.** `ROW EXCLUSIVE` on `node_snapshots` and `ACCESS SHARE` on `pipelines`, plus row locks on the deleted rows
only. Runs, previews and deletes of live pipelines are not blocked. A leftover row has no pipeline, so nothing else
writes it.

**What production will not share with this measurement.** These times come from a desktop with a local NVMe disk. The
production instance was not measured and will be slower. The row count and widths there are unknown until step 1. The
batches bound each transaction, its WAL and the time a lock is held.

**Disk space.** A plain `VACUUM` lets later rows reuse the space but did not shrink the table (1,615 MB before and
after). Returning it to the disk needs `VACUUM FULL`, which takes `ACCESS EXCLUSIVE` on `node_snapshots` and blocks every
read and run for its duration. Do that only in a maintenance window, if at all.

**A side effect worth knowing.** A deleted source's stored file is kept while any `node_snapshots` row still quotes its
key (`StoredObjectDeletionRepository.classify`). Leftover rows can be holding such files; removing the rows lets the
queue delete them.

## Not covered by this query

Rows left under a pipeline that still exists (see design.md, "Measured but not fixed here") are not leftovers in this
sense and are not counted.
