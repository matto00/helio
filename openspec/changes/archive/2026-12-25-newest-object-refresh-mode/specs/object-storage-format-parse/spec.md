## MODIFIED Requirements

### Requirement: Curated errors only

Unsupported formats, malformed content and content over the size bounds SHALL produce a curated, human-readable
error message suitable for the connector fetch-error envelope. The message SHALL NOT contain an exception class
name, a stack trace or raw parser internals, and parsing SHALL NOT throw. A connector that reads several objects as one
source, or the newest of several, MAY put the failing object's position, or that it is the newest object, in front of the
message, and SHALL otherwise forward it unmodified.

#### Scenario: Malformed content per format

- **WHEN** an object is malformed for its format (CSV, JSON or NDJSON that is not valid UTF-8; CSV with no header
  row or with a line whose quotes are unbalanced; JSON that does not parse or whose top level is not an array or
  object; an NDJSON line that does not parse or is not a JSON object; bytes that are not a valid Parquet file)
- **THEN** the result is a curated error naming the format and, for NDJSON, the 1-based line number

#### Scenario: The error reaches the fetch-error envelope

- **WHEN** a connector that reads one object forwards a parse error from this layer as its schema-inference failure
- **THEN** the create response carries it unmodified as `fetchError` with no inferred schema, and the request is not
  a server error

#### Scenario: The error of one of several objects

- **WHEN** the third matched object of a multi-object source does not parse
- **THEN** `fetchError` is `Object 3 (in name order): ` followed by this layer's message
