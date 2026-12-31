# Measurements (task 5.3)

One run of a throwaway spec (`evidence/measure-spec.scala.txt`, not kept as a test), runner output in `evidence/measure.txt`.
An embedded PostgreSQL 14.10 that served nothing else, `fsync`, `synchronous_commit` and `full_page_writes` on, the source's
table in the same server, on the shared desktop (6 cores, other work running). Rows of about 160 characters that do not
compress away. Store limit 10,000 rows. "Write" is the time from the end of the read to the end of the sync: the source lock
is held within it. WAL is the server's, so it is the sync's alone. Allocated is what every thread of the backend's JVM
allocated (not peak heap, and not the database's memory).

| Case (times measured) | Sync ms, median / max | Write ms, median / max | WAL bytes, median | Allocated MB, median |
| --- | --- | --- | --- | --- |
| First sync of 10,000 rows (1) | 413.0 | 75.8 | 1,948,192 | 251.4 |
| Full store, nothing new (20) | 19.4 / 27.5 | 8.1 / 12.3 | 184 | 0.5 |
| Full store, one new row (20) | 22.9 / 112.6 | 14.5 / 102.2 | 1,744 | 0.8 |
| 1,000,000-row table, nothing new, no index on the cursor column (10) | 107.0 / 116.9 | 6.0 / 8.9 | 192 | 0.5 |
| 1,000,000-row table, nothing new, index on the cursor column (10) | 12.7 / 15.3 | 5.2 / 7.0 | 184 | 0.5 |
| One value filling the store: first sync of 9,999 rows (1) | 176.3 | | 2,291,144 | |
| One value filling the store, nothing changed (10) | 62.2 / 70.8 | 5.7 / 9.5 | 192 | 238.7 |
| One value filling the store, one row of that value changed (10) | 128.4 / 141.3 | 63.6 / 67.5 | 2,351,144 | 241.2 |
| 5 s schedule, 100 syncs, full store, one new row each (100) | 15.4 / 56.3 | 9.3 / 34.7 | 1,752 | 0.8 |

The 100 syncs ran over 495 s: 4,886 kB of WAL in total; `webhook_payloads` 27 MB before and after (25 live / 20 dead tuples
before, 125 / 28 after, as PostgreSQL's statistics had them); `source_row_state` 32 kB; 10,000 rows in 121 payloads at the end.

## What this says

- A sync with nothing new writes one small row (under 200 bytes of WAL), as design D11 expects.
- A new row does not rewrite the store: under 2 kB of WAL.
- **The expensive case is one value filling the store** (a bulk load that stamps every row alike): every sync reads all of
  those rows again, about 240 MB allocated in the backend each time, also when nothing changed, and one changed row rewrites
  them (2.3 MB of WAL here). At a 5 s schedule that would be about 28 MB of WAL a minute for one source when a row of the value
  changes each time.
- Without an index on the cursor column the database sorts and scans the whole table each time: 107 ms against 13 ms here.
