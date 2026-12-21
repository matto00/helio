## ADDED Requirements

### Requirement: The text of nested column names is bounded before it is built
The system SHALL bound the text it builds for the names of nested fields, over the whole batch of rows being flattened and
before any of those names is built past the bound. The cost of a batch is the sum, over every nested name visited in every
row (field names and the names of the objects above them), of its length beyond the first 64, where the length
is counted as at most its length in JSON: 6 for a character below U+0020, 2 for a quote or a backslash, 1 for any other. A
top-level name costs
nothing. Classifying objects as maps SHALL be counted the same way, separately, over each distinct object name it builds. A
batch SHALL be refused when either count is over 4,194,304. It SHALL also be refused when the full counted length, with no part
free, of its distinct nested names (each name once per batch, or once per route when a literal dotted key and a nested one give the same name; field names included) is over 16,777,216. Otherwise it SHALL be flattened with the same
columns, order and values as without the bound.

Schema inference (create, refresh, infer, proposal analysis), source preview and pipeline runs SHALL all apply this one
limit and SHALL give the same fixed message, which SHALL NOT contain any key or value of the reply. The refusal SHALL be a
read-limit refusal: `422` on the routes that answer read limits, `fetchError` in the create envelope, and the curated
message naming the source in a run's error log.

#### Scenario: One long key over many children is refused on every read path
- **WHEN** a REST source answers an object with one 2,000-character key holding 17,000 fields
- **THEN** schema inference, source preview and a run each refuse it with the same message, and the message does not contain the key

#### Scenario: Very many fields under one parent are bounded even when each name is short
- **WHEN** one object holds 900,000 fields of four characters under a 59-character parent
- **THEN** it is refused, although no single name is over 64 characters

#### Scenario: Characters that grow in JSON count at their written size
- **WHEN** two batches differ only in that one's long key is made of control characters and the other's of as many letters
- **THEN** the first costs six times as much for that key, and is refused where the letters may still be accepted

#### Scenario: The bound covers all rows together
- **WHEN** each row of a reply is within the limit but the rows together are over it
- **THEN** the batch is refused

#### Scenario: Object-valued children are bounded while classifying
- **WHEN** a reply has one very long key holding thousands of empty objects
- **THEN** it is refused, without first building a name for each of them

#### Scenario: Flat rows are never refused by this limit
- **WHEN** a reply's rows hold no nested objects, whatever the length and number of their keys
- **THEN** this limit does not refuse them

#### Scenario: A large ordinary nested reply is unchanged
- **WHEN** a batch of 25,000 rows holds 60 nested fields each, with names of 40 characters
- **THEN** it is flattened to the same columns and values as before the bound existed

#### Scenario: The boundary is exact
- **WHEN** two batches cost exactly 4,194,304 and 4,194,305
- **THEN** the first is flattened, with the schema, preview and row columns in agreement, and the second is refused

### Requirement: Removing duplicate paths takes time proportional to the row
Flattening one row SHALL NOT take time quadratic in its number of fields to remove duplicate paths; which value wins, and the
order of the result, SHALL be unchanged.

#### Scenario: A row of 80,000 fields
- **WHEN** a row of 80,000 nested fields is flattened
- **THEN** it completes in well under a second, with the same leaves as before

### Requirement: Display names take time proportional to the name
Deriving a field's display name SHALL take time and memory proportional to the length of its name, and SHALL give the same
result as before for every name.

#### Scenario: A very long key
- **WHEN** a schema is inferred from an object whose one key has 1,000,000 characters
- **THEN** inference completes without copying the name once per character
