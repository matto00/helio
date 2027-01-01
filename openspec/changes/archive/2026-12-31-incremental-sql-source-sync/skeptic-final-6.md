## Skeptic Report — final gate (round 0, skeptic-final-6.md)

Reviewed: `67ea76ecf6972236894438e0340120e83c9bf154`, the whole change. Final review 5 confirmed it up to `48a7074b6`; this review read everything since,
which is `81e66edf7` ("A sync counts the memory of everything it keeps") and the record of evaluation 9.

### What I verified (with evidence)

- **Everything a sync keeps is counted, before it is kept.** `SqlRowReader.loop` adds the cursor value and the texts written from a row to the row's own
  estimate, and checks the limit before the row or its cursor value is kept. `SqlSyncService` counts what the write holds before anything of the write is
  built. I followed the second try after a lost race, several sources in one run, the check made on saving, the refresh route, the sample after an edit and
  the rewrite of stored rows, and found nothing a sync keeps in proportion to its rows that is left out.
- **Everything is given back on every way out.** Success, a refused read, a failed write, a lost race and a full pool all end in the same settle and close.
  The first try's share is closed before the second starts. My probe found the pool empty after refusals and after catching up.
- **A sync too large changes nothing.** The refusal comes before the one transaction that writes. The service spec compares rows, last value, digest, counters,
  number of the sync, columns and payloads before and after; the run spec does so through a pipeline run.
- **The way out is real.** I ran two probes outside the worktree, against this commit's classes:
  - A source synced well, then met a larger batch with shared cursor values. Three syncs were refused and changed nothing. With a lower row cap it caught up
    in small steps, and every row was there exactly once with its exact text.
  - Through the routes: a refresh was refused with the source's name and the row cap message; the real edit of the row cap kept rows and last value; the next
    runs read on to the newest row.
- **Order of checks.** A row is checked for the size of its numbers, then counted, then its cursor value is read. Too large comes before busy, as before.
- **Reads that are not syncs** use the hooks' defaults, which add nothing. Their limits, order and messages are unchanged.
- **Parentheses around a query** are counted in one pass. I checked the new rule against the old one by reading, edge cases included.
- **Numbers from a database** are still checked for size before they are converted, now also before the cursor value is read.
- **The new tests can fail.** The recorded run without the code has 8 failures across the new tests. Deliberate faults turned the payload, read-back and
  parentheses tests red.
- **Names, comments, specs and docs.** The design, both spec files and the connectors README say what the code does. The sentence and scenario are the same
  in both spec files.

### Runs by me on this head

- `SqlSyncMySqlSpec` and `SqlSyncRunSpec`: 21 tests, 21 passed, 0 cancelled, exit status 0.
- The two probes above: 3 tests, 3 passed.
- Not repeated, by instruction: the other targeted specs and checks recorded as green on `81e66edf7`. The full backend suite follows this review.

### Acceptance criteria

The tracing in final reviews 2 to 4 stands; this commit takes no behaviour away from it. The requirement about a bounded part gained one sentence and one
scenario, and both are met as shown above. No UI file, route or schema changed.

### Verdict: CONFIRM

### Non-blocking notes

- The comment on the claim in `SqlSyncService` is a little too strong for MySQL, where a sync of large rows can ask the pool for a further share before its
  write. If the pool is full at that moment the sync ends as busy and changes nothing, as the next lines say.
