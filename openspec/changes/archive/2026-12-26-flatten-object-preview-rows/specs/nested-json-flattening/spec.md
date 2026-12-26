## ADDED Requirements

### Requirement: A single-file object-storage preview shows the schema's columns
The preview of a `gcs` or `s3` source that reads one object SHALL flatten its rows with the shared traversal, deciding which
nested objects are maps over the same rows its schema is inferred from. The keys of the previewed rows, taken together, SHALL
be exactly the inferred schema's column names, including a column that none of the shown rows holds, which SHALL be null. No
previewed value SHALL be a JSON object. At most 10 rows SHALL be shown. A file whose schema inference is refused by a limit on
nested names SHALL have its preview refused with the same limit text as a `422` that names the source.

#### Scenario: One nested file, both vendors
- **WHEN** a single-object source reads a JSON file whose rows hold `{"id": 1, "address": {"city": "Oslo", "geo": {"lat": 1.5}}}`
- **THEN** the preview, the inferred schema and a run all have the columns `address.city`, `address.geo.lat` and `id`

#### Scenario: Prefix, pattern and newest-file sources
- **WHEN** the same file is read through a prefix, a pattern or the newest-file mode
- **THEN** the preview, the inferred schema and a run have the same columns

#### Scenario: A map is one column in the preview too
- **WHEN** a nested object's keys differ from row to row, so the schema has it as one column, while the first 10 rows alone would look like a struct
- **THEN** the preview shows that one column, holding JSON text

#### Scenario: A column that starts after the shown rows
- **WHEN** a nested field first appears in row 11 of a file of 20 rows
- **THEN** the preview shows 10 rows and has that column, with null

#### Scenario: A file over a nested-name limit
- **WHEN** a file's nested object holds nine names that share one hash code
- **THEN** the preview is refused with the text schema inference gives, naming the source and quoting none of the names
