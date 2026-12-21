## ADDED Requirements

### Requirement: An uneven CSV row is refused without storing its extra fields

When a csv->json step reads a row whose field count differs from the header's, it SHALL fail with `csv-malformed`, naming the row's real field count and the expected one. It MUST NOT store the text of a field past the header's width, nor store rows after the first uneven one.

#### Scenario: One very wide row
- **WHEN** the content is a 2-column header followed by a row of 200,000 fields
- **THEN** the run fails with `csv-malformed` naming 200000 columns against 2, and the extra fields are not stored

#### Scenario: An unterminated quote after an uneven row
- **WHEN** an uneven row is followed by a quoted field that never closes
- **THEN** the run fails with the unterminated-quote message, as it did before
