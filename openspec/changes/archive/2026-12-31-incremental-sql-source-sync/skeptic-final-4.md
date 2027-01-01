## Skeptic Report — final gate (round 0, skeptic-final-4.md)

Reviewed: `c130e8976da36ce1e1ab2ecef5d0c7d83c106b17` against `8b8e81df2a3cd93cd2851e53149d52e78d69dbe2` (`origin/main`, resolved live). Everything up to `9a284c99f` is covered by
final review 3; I read `git diff 9a284c99f HEAD` in full. Reason for this round: numbers from a database are checked for size before they are converted.

### What I ran

- `SqlRowReaderSpec`, `SqlCursorValueSpec`, `SqlSyncMySqlSpec` on HEAD: 52 tests, 0 failed, 0 cancelled, exit 0.
- My own probe with HEAD's classes on PostgreSQL 18: 6,000 rows with five number columns (`numeric` without limits, with a negative scale and with a wide one, int8, int4), including
  the largest values the types hold, in text and in binary form.
  - Each value is equal to itself read back from its stored text, equal across the two forms, and found by the database when bound as the parameter.
  - 60,000 cells, no mismatch. Refused: only `NaN` and the two infinities. A control pair of two different numbers compares unequal.

Not run by me, by the orchestrator's instruction: the full backend suite, which follows this review, and the 237 tests and jest recorded for `c32b99b8d`.
No MySQL 8 server was at hand here; the MySQL spec ran on MariaDB.

### A real value refused, changed or unequal to its stored self

- **Cursor numbers.** The limits are those of the widest PostgreSQL `numeric`. A number has one form (no trailing zeros, one zero), so equal values are equal objects, however they were written.
- **Whole numbers, PostgreSQL.** The text of every int2, int4, int8 and oid fits. A cell in binary form goes straight to the driver. Nulls stay null.
- **mysql `DECIMAL` and `BIGINT UNSIGNED`.** The limit covers the widest `ZEROFILL`. The driver has one name for an unsigned bigint, with or without `ZEROFILL`, and the reader looks for that name.
- **Cursor type on PostgreSQL.** The JDBC type, precision and width tell the allowed types apart; the driver answers these from what the result carries. The type table runs in both forms and with a role that cannot read
  the catalogue.

### Ordinary SQL sources and webhook sources

Preview, schema detection, samples and runs use the one row loop. Its conversions are those of `main`, with a check before them; only an unsigned bigint past `Long`, which failed before, is now read. No
extra statement is sent for a result. No webhook code changed since final review 3.

### Numbers still converted unchecked in the SQL reads

None found. I went through every read of a result in `domain/connectors`. Floats, booleans and the remaining types are parsed by the driver without writing digits out; the session checks read text only.

### Archive, specs, texts, tests

- The three synced specs hold the requirements of the archived deltas word for word. `tasks.md` has no open task. `changed-files.md` lists every changed file of `backend`, `frontend` and `schemas`.
- D4 says what the code does. Comments, names and reports since final review 3 are plain.
- The new tests can fail: each refusal is asserted together with the driver conversion that must not happen, and evaluations 6 and 7 name the red runs. They are unit tests on the fake connection, one table on the embedded PostgreSQL and
  one case in the existing MySQL spec. That is the cheapest level for each.

### Acceptance criteria

Nothing in this round changes the sync's write, the clearing or the settings. The criteria traced in final reviews 2 and 3 still hold; the two that depend on comparing values (rows at the last value, overlapping reads) are the ones the probe above
checks again.

### Verdict: CONFIRM

### Non-blocking notes

1. `be read quickly from its widest texts` asserts a time. Its margin is ample, but it is the one test here that could fail on a stalled machine.
2. Squash before the push, as planned.
