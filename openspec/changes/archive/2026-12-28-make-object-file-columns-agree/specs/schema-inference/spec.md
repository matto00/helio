## REMOVED Requirements

### Requirement: CSV schema inference
**Reason**: It said inference samples 100 rows. Inference has read every row since HEL-1424.
**Migration**: None. "CSV schema inference over every row" restates the requirement as the code behaves.

## ADDED Requirements

### Requirement: CSV schema inference over every row
The `SchemaInferenceEngine.fromCsv` function SHALL accept a raw CSV string (first row = headers), read every data row (blank lines excepted), and return an `InferredSchema`. Every field SHALL be inferred as `StringType`, because the CSV row loader materializes every cell as a `String` and never casts it; a declared column type MUST match the runtime type of that column's materialized values. A caller that needs numeric or temporal values from a CSV column SHALL obtain them with an explicit `cast` step, which converts the values themselves. Empty cells SHALL mark the field as nullable. A data row with fewer cells than there are headers SHALL be treated as supplying an empty cell for each missing trailing column, so a column absent from a ragged row is marked nullable — the CSV path therefore already honours absence as evidence of nullability, consistent with the JSON path's composed rule. The CSV path SHALL continue to conflate "present but empty" with "absent": both mark the column nullable. This is a deliberate, retained divergence from the JSON path, where an empty string is a present, non-null `StringType` value; CSV has no on-the-wire encoding that distinguishes the two. Parsing SHALL comply with RFC 4180: fields MAY be enclosed in double-quotes; a double-quote inside a quoted field is escaped as two consecutive double-quotes (`""`); both CRLF and LF line endings SHALL be accepted.

#### Scenario: Header row becomes field names
- **WHEN** `fromCsv` is called with a CSV whose first row is `id,name,score`
- **THEN** the result contains fields named `id`, `name`, and `score`

#### Scenario: Integer column detected
- **WHEN** every non-empty value in a column parses as a whole number
- **THEN** the field is inferred as `StringType`, matching the `String` the row loader materializes

#### Scenario: Float widens from integer
- **WHEN** a column contains both `1` and `1.5`
- **THEN** the field is inferred as `StringType`

#### Scenario: Boolean detection
- **WHEN** every non-empty value in a column is `true`/`false` (case-insensitive)
- **THEN** the field is inferred as `StringType`

#### Scenario: Timestamp detection in CSV
- **WHEN** every non-empty value in a column matches a supported date/datetime pattern
- **THEN** the field is inferred as `StringType`

#### Scenario: String is the widest type
- **WHEN** a column contains mixed values that don't fit any narrower type
- **THEN** the field is inferred as `StringType`, as every CSV column now is

#### Scenario: Declared type matches the materialized runtime type
- **WHEN** a CSV source's inferred schema is compared against the runtime values the pipeline engine loads from the same CSV
- **THEN** every column declared `string` holds values whose runtime type is `String`

#### Scenario: Empty cell marks field nullable
- **WHEN** any cell in a column is empty
- **THEN** that field is marked `nullable = true`

#### Scenario: Ragged short row marks its missing trailing columns nullable
- **WHEN** a CSV has three headers and one data row supplies only two cells
- **THEN** the third column is marked `nullable = true`, on the same absence-as-evidence basis the JSON path uses

#### Scenario: Every row counts towards nullability
- **WHEN** `fromCsv` is called with a CSV of more than 100 data rows and a cell is empty only after row 100
- **THEN** that field is marked `nullable = true`

#### Scenario: Quoted field with embedded comma is parsed as one field
- **WHEN** a CSV row contains `"Smith, John",30`
- **THEN** the first field value is `Smith, John` and the second is `30`

#### Scenario: Escaped double-quote inside quoted field
- **WHEN** a CSV row contains `"say ""hello""",ok`
- **THEN** the first field value is `say "hello"` and the second is `ok`

#### Scenario: CRLF line endings are accepted
- **WHEN** the CSV uses CRLF (`\r\n`) line endings
- **THEN** `fromCsv` produces the same result as the equivalent LF-only CSV
