## Evaluation Report — EVAL_CYCLES=2 (evaluation-6.md)

Scope: the size check of numbers from a database, at head `7a4b79e770b9f295cf841b51ebdb5f1a84fd7dd2`; everything before is covered by evaluation 4 and
final review 3.

### Phase 1: Spec Review — PASS

- D4 in `design.md` matches the code. `changed-files.md` is up to date. C1 is not affected.

### Phase 2: Code Review — FAIL

- **Change request of evaluation 5: done.** 3,000,000 generated texts (signs, exponents, missing whole or fraction part, zeros, the accepted limits) give the
  same value object, or the same refusal, as `number` of the text's `BigDecimal`. The only difference is a zero whose exponent is outside `Int`, which no
  column gives.
- **Whole numbers, PostgreSQL.** Every int2, int4, int8 and oid value has at most 20 characters and reads as on main, in text and in binary form. A column of
  a domain arrives as its base type. Nulls and results without rows are not touched. The pool does not wrap the result's metadata, and if it did, the cell
  would be judged by its text.
- **mysql.** 255 bytes covers the widest `ZEROFILL` and `DECIMAL(65,30)`; the unsigned maximum reads exactly.
- **Hot path.** In text form the driver hands out its own array, so the check is one loop over at most 20 bytes; a few percent is plausible. In binary form
  there is no check. What can be settled once for a result is, except for the first change request below.
- **Tests can fail.** The two tests of the row reader's check were red without it.
- Numbers from a database are checked for size before they are converted. Two places are left, and one costs a query; see Change Requests.

Gates: by the orchestrator's instruction the 231 tests and the hook run on this head were not run again. Spot check: `SqlRowReaderSpec`, `SqlCursorValueSpec`
and `SqlNonFiniteNumberSpec`, 52 tests, green. The full backend suite follows.

### Phase 3: UI Review — N/A

No UI file, route, schema or spec changed.

### Overall: FAIL

### Change Requests

1. **`SqlRowReader.loop`, `unsigned`: ask for the column's type name on mysql only.** On PostgreSQL the driver answers `getColumnTypeName` with a catalogue
   query of its own, so a read with an int8 column of a table now sends a second statement that it does not send on main. Put `mysql &&` first.
   Test: the fake connection counts `getColumnTypeName`; a PostgreSQL read with a `BIGINT` column makes no such call.
2. **`SqlSyncRead.columnAt`: the same query for the cursor column.** On PostgreSQL take the type from what the driver already holds: `getColumnType`,
   `getPrecision` (19 for int8, 10 for oid) and, for `timestamp` against `timestamptz`, which share a JDBC type, `getColumnDisplaySize` together with
   `getScale` (`timestamptz` is 6 wider at the same scale). Any other way that sends no catalogue query is as good. The same columns must be allowed and
   refused as now. Test: every allowed type, every scale of the two time stamps, and oid, money, float, text and time refused, on the embedded PostgreSQL.
3. **`SqlRowReader.loop`, `measured`: a mysql `DECIMAL` cell is checked for its length, not for its characters.** mysql writes a `DECIMAL` with digits, one
   sign and one point only. Refuse a cell with any other character, before `each` and before the conversion, as `isWholeNumber` does for PostgreSQL.
   Test: a short `DECIMAL` cell with another character is refused and `getDouble` is not called; the widest `DECIMAL(65,30)` still reads.

### Critical Path

This is the last failure the budget of 3 allows. All three requests are small and local: 1 is one condition, 3 one loop, 2 one function with its table.
Recommendation: allow one more round for exactly these three, then a check of that diff alone.

### Non-blocking Suggestions

- None.
