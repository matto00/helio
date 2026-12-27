# Measurements: a row cap of 10,000 or 25,000 (task 3.10, AC 8)

## For the owner, in plain words

A source that adds rows keeps the newest ones and drops the oldest. Besides the row cap there are two fixed size limits: 16 MiB of
stored text and 128 MiB of server memory to read the source. **The memory limit is often reached before the row cap.**

|                                                     | cap 10,000 (proposed)              | cap 25,000                                  |
| --------------------------------------------------- | ---------------------------------- | ------------------------------------------- |
| Small rows (10 fields), one row per delivery        | keeps 10,000                       | keeps about 16,500 (memory)                 |
| Small rows, 6,000 rows per delivery                 | keeps 10,000                       | keeps 24,000 (memory)                       |
| Wide rows (200 fields), one row per delivery        | keeps about 1,000 (memory)         | the same                                    |
| Wide rows, 1,000 rows per delivery                  | keeps 1,000: only the newest (memory) | the same                                 |
| Very large rows (2 MB each)                         | keeps 8 (text size)                | the same                                    |
| Does a pass-through pipeline still update by itself? | **yes, always**                    | **no, for small rows: it stops past 10,000** |
| Full small-row sources one pipeline can read        | 4 or 5                             | 2                                           |

- **At 25,000 a pass-through pipeline stops updating by itself** as soon as it has run once over more than 10,000 rows, and running it
  by hand does not bring it back. That is the existing 10,000-row limit on automatic runs.
- **25,000 rows would not really be 25,000.** Reaching it for small rows sent one at a time needs about 195 MiB of read memory instead
  of 128. Wide rows would need about 3 GB, far more than the server holds for all reads together (352 MiB).
- **A pipeline over too many full sources answers "busy, try again shortly" every time**, although trying again never helps. With the
  10,000 cap the 5th or 6th full small-row source does it; with wide rows the 5th; with sources at the memory limit the 3rd.
- **Wide rows sent in big batches behave almost like "replace"**: one batch of 1,000 wide rows uses most of the memory limit, so the
  next batch pushes the whole previous one out. The source page says that older rows were dropped.
- What it costs the database is small for small deliveries (under 10 MiB a source). Large deliveries cost more: a source that keeps
  receiving big batches, or single rows of 2 MB, holds 50 to 220 MiB until PostgreSQL's cleanup runs.

**Recommendation: 10,000.** It is the number at which automatic updates keep working, and 25,000 buys little: more rows only for small
rows, at twice the memory per read.

## How it was measured

2026-12-26, a harness that was run by hand and is not committed (copy:
`.concertino/scratch/HEL-606/IncrementalCapMeasure.scala.txt`; raw output `measure.txt` and `measure-sources.txt` beside it). Test
JVM with a 2 GiB heap, embedded PostgreSQL, the app's row-level security roles, the real parse, append and trim, the real run route.
The cap was injected (`StoredRowsCap`). The desktop was shared with other lanes, so times are indicative. Each case fills a fresh
source until rows are first dropped, then sends 100 further deliveries.

"Typical" is 10 fields, about 265 B a row. "Wide" is 200 integer fields, about 2 KB a row. "Widest" is one string of 2 MB.
"Claim" is what a read reserves from the 352 MiB rows pool (the sum of the stored `heap_bytes`).

## Which limit binds, and what is kept

| shape, delivery      | cap    | binds  | rows kept | deliveries kept | text MiB | claim MiB | auto-runs after |
| -------------------- | ------ | ------ | --------- | --------------- | -------- | --------- | --------------- |
| typical, one row     | 10,000 | rows   | 10,000    | 10,000          | 2.5      | 77.7      | yes             |
| typical, 6,000 rows  | 10,000 | rows   | 10,000    | 2               | 3.1      | 63.2      | yes             |
| wide, one row        | 10,000 | memory | 1,010     | 1,010           | 1.9      | 128.0     | yes             |
| wide, 1,000 rows     | 10,000 | memory | 1,000     | 1               | 2.0      | 81.3      | yes             |
| widest, one row      | 10,000 | bytes  | 8         | 8               | 15.3     | 95.4      | yes             |
| typical, one row     | 25,000 | memory | 16,476    | 16,476          | 4.2      | 128.0     | **no**          |
| typical, 6,000 rows  | 25,000 | memory | 24,000    | 4               | 6.2      | 126.4     | **no**          |
| wide, one row        | 25,000 | memory | 1,010     | 1,010           | 1.9      | 128.0     | yes             |
| wide, 1,000 rows     | 25,000 | memory | 1,000     | 1               | 2.0      | 81.3      | yes             |
| widest, one row      | 25,000 | bytes  | 8         | 8               | 15.3     | 95.4      | yes             |

(The raw output labels the 25,000 / 6,000-row case `binds=rows`. That label was the harness's rough guess and is wrong: 24,000 is
under 25,000, and a fifth delivery would pass 128 MiB.)

## What a real 25,000-row cap would need

From the measured claim and text per row:

| shape, delivery     | read memory for 25,000 rows | stored text  |
| ------------------- | --------------------------- | ------------ |
| typical, 6,000 rows | 132 MiB                     | 6.4 MiB      |
| typical, one row    | 194 MiB                     | 6.3 MiB      |
| wide, 1,000 rows    | 2,032 MiB                   | 49 MiB       |
| wide, one row       | 3,168 MiB                   | 47 MiB       |
| widest              | about 291 GiB               | about 47 GiB |

## Database size, write time, WAL

Table size is `pg_total_relation_size('webhook_payloads')`, TOAST and indexes included. "Append" is the whole write transaction,
during which the source row is locked. Autovacuum had no real chance to run during the 100 deliveries.

| case (cap 10,000 / 25,000)  | after filling, MiB | after 100 more, MiB | WAL per 100, MiB | parse, ms (median) | append, ms median / p95        |
| --------------------------- | ------------------ | ------------------- | ---------------- | ------------------ | ------------------------------ |
| typical, one row            | 5.3 / 8.6          | 5.4 / 8.6           | 0.1 / 0.1        | 0.4 / 0.3          | 9.5 / 13.3 and 12.1 / 13.0     |
| typical, 6,000 rows         | 1.7 / 4.2          | 83.9 / 76.7         | 87 / 91          | 441 / 405          | 27.7 / 36.9 and 20.0 / 24.2    |
| wide, one row               | 1.8 / 1.8          | 1.8 / 2.0           | 0.2 / 0.2        | 0.5 / 0.5          | 2.4 / 2.9 and 2.4 / 2.9        |
| wide, 1,000 rows            | 1.7 / 1.7          | 81.9 / 47.0         | 85 / 86          | 293 / 276          | 55.1 / 60.3 and 53.1 / 55.6    |
| widest                      | 17.9 / 17.9        | 215.8 / 215.8       | 208 / 212        | 45 / 48            | 8.6 / 25.6 and 8.4 / 26.7      |

With one-row payloads the append grows with the number of them (the trim's cumulative scan): about 10 ms at 10,000 and 12 ms at
16,000.

## Memory and time of a run and of a preview

Peak live heap above the level before the read, sampled after forced collections every 15 ms over four reads, so it is a lower
bound: a short spike can be missed. It covers reading the source into rows, which is what the claim prices, not the steps after. The
text is read before the claim is taken, and is listed beside it. A preview reads only the newest deliveries that hold 10 rows.

| case                 | run: peak / claim + text, MiB | run route, ms | preview: peak / claim + text, MiB | preview read, ms |
| -------------------- | ----------------------------- | ------------- | --------------------------------- | ---------------- |
| typical, one row     | 22 / 78 + 2.5                 | 387           | 0.5 / 0.1 + 0.0                   | 14               |
| typical, 6,000 rows  | 23 / 63 + 3.1                 | 179           | 12 / 32 + 1.5                     | 26               |
| wide, one row        | 44 / 128 + 1.9                | 225           | 0.5 / 1.3 + 0.0                   | 3                |
| wide, 1,000 rows     | 43 / 81 + 2.0                 | 242           | 43 / 81 + 2.0                     | 95               |
| widest               | 32 / 95 + 15                  | 189           | 33 / 95 + 15                      | 77               |
| typical, one, 25,000 | 35 / 128 + 4.2                | 186           | 0.5 / 0.1 + 0.0                   | 9                |
| typical, full, 25,000 | 55 / 126 + 6.2               | 216           | 12 / 32 + 1.5                     | 24               |

Every measured peak is under the claim. A preview is as dear as a run when one delivery is as large as the whole source.

## Full sources in one pipeline

Each pipeline had `k` roots, each a full source, and was run twice (HTTP status of both). A run of over-many sources answered `503`
with "Server busy holding other source reads' rows" both times, with nothing else running.

| sources filled by           | cap    | claim each, MiB | largest `k` that ran | always busy at |
| --------------------------- | ------ | --------------- | -------------------- | -------------- |
| typical, 6,000 rows         | 10,000 | 63.2            | 5                    | 6              |
| typical, one row            | 10,000 | 77.7            | 4                    | 5              |
| wide, 1,000 rows            | 10,000 | 81.3            | 4                    | 5              |
| typical, one row (at memory limit) | 25,000 | 128.0    | 2                    | 3              |

The one-row sources after the first were copies of its stored rows made in SQL. The existing pool behaves this way for several large
CSV sources too; the cap only makes it easier to reach.
