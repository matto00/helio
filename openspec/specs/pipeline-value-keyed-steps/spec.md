# pipeline-value-keyed-steps Specification

## Purpose
Steps that group, index or de-duplicate rows by cell values take time in step with their input whatever the values
are, and give the same result as before for any values.

## Requirements

### Requirement: Value-keyed steps do not degrade on values that share a hash code
The `aggregate`, `groupby`, `pivot`, `join`, `lookup`, `dedupe`, `window`, `fillnull` (mode) and `assert` (`unique`)
steps SHALL NOT take time that grows with the square of the number of distinct key values, including values chosen
to share one hash code. Such values SHALL be processed, not refused, unless the owner rules otherwise for `pivot`'s
generated column names.

#### Scenario: Grouping by values that share one hash code
- **WHEN** an `aggregate` step groups 16,000 rows whose group-by values are distinct strings sharing one hash code
- **THEN** the step completes in time comparable to the same number of ordinary distinct values, and emits one row
  per distinct value

#### Scenario: Joining on values that share one hash code
- **WHEN** a `join` or `lookup` step matches thousands of left rows against right rows whose key values share one
  hash code
- **THEN** every left row is matched exactly as it would be for ordinary values, in comparable time

#### Scenario: De-duplicating values that share one hash code
- **WHEN** a `dedupe` step (keep first or keep last) runs over rows whose key values share one hash code
- **THEN** it keeps the same rows as for any other values, in comparable time

### Requirement: Value-keyed steps give the same output as before
For any input rows, each of those steps SHALL produce the same output rows, in the same order, with the same values,
as before this change; values that fall in one group today (including equal numbers of different types with the
same hash code) SHALL still fall in one group, and values that fall in separate groups today (including separate
not-a-number values, and equal numbers with different hash codes) SHALL still fall in separate groups. The only exceptions concern numbers of different types that compare equal today (two of them, or three where `==` is not transitive), and the one pivot row shape below:
- A pair equal only through floating-point rounding (a whole number against a decimal of magnitude 2^24 or more for
  single precision, 2^53 or more for double precision) MAY fall in separate groups, and in `join` and `lookup` MAY
  fail to match, where today they are one, only when 9 or more distinct values share its hash code; in such a hash
  code, other values equal to one of that pair MAY be grouped differently too.
- In `join` and `lookup`, a left value SHALL match only right values with the same hash code: a pair of equal numbers
  with different hash codes (a rounding pair, or a whole number beyond the 64-bit integer range against the decimal of
  the same value) SHALL NOT match, where today it matches or not depending on the other keys present.
- An equal pair with DIFFERENT hash codes (for example `BigDecimal("4E19")` with `4.0E19`, or `Long` 2^53+1 with `Double` 2^53): `count_distinct` MAY count
  it as two values where today's `toSet`, which compares with `==` and no hash check, counts one. (Grouping, dedupe, window and mode already keep such a pair
  apart today and still do.)
- Three or more numbers of different types with one hash code where `==` is not transitive (for example `Long` 2^60,
  `Double` 2^60 and `BigDecimal(2^60)`): `count_distinct` MAY count them differently from before, now as `groupBy`,
  `distinct` and `assert unique` count them (today's `toSet` can count that triple as 3 depending on insertion order).
- `pivot` rows whose generated column names are crowded (more than 8 different names with one hash code, which only a pivot can produce): the row SHALL hold
  exactly the same keys and values as before, but its map is insertion-ordered (index fields first, then the value columns in group order) instead of a
  `HashMap`, so its field order and map class differ from before. A pivot with 8 or fewer names per hash code is unchanged, field order and map class included.

#### Scenario: Ordinary data
- **WHEN** any of those steps runs over a real fixture or generated ordinary rows
- **THEN** its output is byte-identical to the output before this change, row order included

#### Scenario: Equal numbers of different types
- **WHEN** a group-by column holds `1` as an integer in one row and `1.0` as a decimal in another
- **THEN** both rows fall in one group, as before

#### Scenario: Not-a-number values
- **WHEN** a column cast to a decimal holds "NaN" in twenty rows
- **THEN** each of those rows is its own group, as before

#### Scenario: A crowded pivot row
- **WHEN** a pivot generates more than 8 different column names that share one hash code
- **THEN** the row equals the row before this change as a map (same keys, same values), and its fields are in insertion order
