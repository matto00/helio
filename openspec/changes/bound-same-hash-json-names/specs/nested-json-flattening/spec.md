## ADDED Requirements

### Requirement: Column names that share one hash code are refused before rows are built
The system SHALL refuse a batch in which more than 8 different column names share one hash code (`String.hashCode`), before
it builds any hashed collection whose cost depends on them. The names counted are the full dotted names of the columns the
batch would produce, over all its rows and nesting levels, each once (or once per route when a literal dotted key and a nested
one give the same name). A name that is only ever the parent of nested fields is not a column and SHALL NOT count. Names under a path classified as a map, or inside an array, are not column names and SHALL NOT count.

Schema inference, source preview and pipeline runs SHALL give the same fixed message, which SHALL NOT contain any key or
value of the reply. The refusal SHALL be a read-limit refusal: `422` on the routes that answer read limits, `fetchError` in
the create envelope, and the curated message naming the source in a run's error log.

#### Scenario: Many clashing names in one object
- **WHEN** a REST source answers one object with nine different field names that share one hash code
- **THEN** inference, preview and a run each refuse it with the same message, and the message holds none of the names

#### Scenario: Clashing names spread over the rows
- **WHEN** no single row has more than 8 names sharing a hash code but the rows together have 9
- **THEN** the batch is refused

#### Scenario: Clashing names inside a nested object
- **WHEN** a nested object holds nine names that share one hash code
- **THEN** the batch is refused

#### Scenario: Names that clash only as full names
- **WHEN** nine different dotted names share one hash code although no nine keys of one object do
- **THEN** the batch is refused

#### Scenario: The boundary
- **WHEN** a batch has exactly 8 different names sharing one hash code, repeated in every row
- **THEN** it is flattened as before

#### Scenario: Clashing names of parents only
- **WHEN** nine objects whose names share one hash code each hold a differently named field, and those full names do not clash
- **THEN** the batch is flattened as before

#### Scenario: Clashing keys that are data
- **WHEN** the clashing keys are under a path classified as a map, or in an object inside an array
- **THEN** the batch is not refused for them

#### Scenario: An ordinary wide reply
- **WHEN** a reply has thousands of ordinary field names
- **THEN** its schema, preview and rows are the same as before this check existed

### Requirement: Classifying a batch takes time in step with its size
Finding which paths are maps SHALL look at each field of each row a fixed number of times per nesting level. It SHALL NOT
search every row for every distinct name of the batch.

#### Scenario: Every row has its own names
- **WHEN** a batch has thousands of rows and no two rows share a field name
- **THEN** the number of field look-ups grows with the number of fields, not with rows times names, and the result is unchanged
