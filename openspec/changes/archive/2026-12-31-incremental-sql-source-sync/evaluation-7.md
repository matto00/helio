## Evaluation Report — EVAL_CYCLES=3 (evaluation-7.md)

Scope: commit `c32b99b8dc4586addfd4ae0ca6b66f29d691dcc1`, which answers the three change requests of evaluation 6. Everything before it is covered by
evaluations 4 to 6 and final review 3.

### Phase 1: Spec Review — PASS

- The three requests are done and nothing else changed. The cursor types that D4 allows are allowed as before. `changed-files.md` names the new file.

### Phase 2: Code Review — PASS

1. **`SqlRowReader` asks for a type name on mysql only: done.** No other production code asks for it. The test was red without the change.
2. **`SqlSyncRead` takes the PostgreSQL cursor type from what the driver holds: done.**
   - In the driver's classes (42.7.13), each of the JDBC types the rule accepts belongs to one built-in type, but for two pairs. `oid` and `int8` differ in
     precision (10 and 19). The two time stamps differ in display size less scale: 22, 24 or 23 without a zone, 28, 30 or 29 with one, at scale 0, 1
     and above. The limit of 26 lies between them at every scale.
   - A type the driver does not know in advance is always answered as an array, a composite, a domain, text or "other", so it is refused. For such a type
     the driver still sends one statement, of text and boolean columns only. The row loop asks the same question for every column on main too, and the
     answer is kept for the connection. It needs no change.
   - On PostgreSQL 18 the new rule and the old one gave the same answer for 490 types, in text and in binary form: every type of the catalogue, every scale
     of both time stamps, numerics with a negative and a large scale, domains, a domain of a domain, enums and composites. 28 are allowed.
   - Serial and identity columns are whole numbers, also for a role that may not read the catalogue's column table; the old way fails for that role.
   - A user's own type that carries a built-in type's name is now refused. That is right: its values are not numbers or times.
3. **A mysql `DECIMAL` cell holds only digits, one sign and one point: done.** MariaDB 13.1 gave 1,336 cells of stored and computed decimals per protocol
   (text and prepared), under four SQL modes: signed, `UNSIGNED`, `ZEROFILL`, widest, smallest, sums, averages, quotients, casts and literals. All pass the
   check. By its documented format MySQL 8 writes them the same way; no MySQL 8 server was at hand here.

- **Hot path.** The PostgreSQL path of a cell is unchanged. On mysql the loop runs over the array that was fetched already.
- **Tests can fail.** The two tests of the row reader were red before the change. The third test of `SqlSyncCursorTypeSpec` takes away the right that the
  old way needs, and the old way was seen to fail without it. The type table is a guard: it passes with either way.
- **Standards.** Names and comments are plain, no dead code, no file past its budget.

Gates: by the orchestrator's instruction the 237 tests and the hook run on this head were not run again. Spot check: `SqlSyncCursorTypeSpec`,
`SqlRowReaderSpec` and `SqlSyncMySqlSpec`, 36 tests, green, none cancelled. The full backend suite follows.

### Phase 3: UI Review — N/A

No UI file, route, schema or spec changed.

### Overall: PASS

### Non-blocking Suggestions

- None.
