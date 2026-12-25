# object-storage-format-parse Specification

## Purpose
Turns the bytes of one stored object plus an optional format hint into normalised rows (one JSON object per row) for
CSV, JSON, NDJSON and Parquet, so every object-storage and file connector parses through one bounded, curated path.

## Requirements

### Requirement: Format detection precedence

The parse layer SHALL resolve an object's format from the explicit `format` setting when one is given, and only
otherwise from the object key's extension. Explicit `format` values and extensions SHALL be matched
case-insensitively. Recognised values are `csv`, `json`, `ndjson` and `parquet`; the extensions `.csv`, `.json`,
`.ndjson`, `.jsonl` and `.parquet` map to them. An explicit value that is not recognised SHALL be an error, never a
fallback to the extension.

#### Scenario: Explicit format overrides the extension

- **WHEN** the explicit format is `ndjson` and the object key is `exports/data.json`
- **THEN** the object is parsed as NDJSON

#### Scenario: Extension is used when no format is given

- **WHEN** no explicit format is given and the object key is `exports/DATA.PARQUET`
- **THEN** the object is parsed as Parquet

#### Scenario: Unrecognised explicit format

- **WHEN** the explicit format is `xml`
- **THEN** the result is a curated error naming the supported formats, and no parse is attempted

#### Scenario: Unrecognised extension and no explicit format

- **WHEN** no explicit format is given and the object key is `exports/data.txt` or has no extension
- **THEN** the result is a curated error asking for an explicit format and naming the supported formats

### Requirement: Normalised row shape

Every format SHALL produce rows as JSON objects keyed by column or field name, in the shape the shared
schema-inference facade consumes, so that inference over the rows needs no per-format code.

#### Scenario: CSV rows

- **WHEN** a UTF-8 CSV object with a header row is parsed
- **THEN** each non-blank data line is one row whose values are the cell strings, a blank cell and a missing trailing
  cell are null, and a blank line yields no row, exactly as the existing CSV run path reads the same bytes

#### Scenario: JSON array or single object

- **WHEN** a JSON object whose top level is an array of objects is parsed
- **THEN** each object element is one row, with the same element selection schema inference applies to JSON today
- **WHEN** the top level is a single object
- **THEN** that object is the only row

#### Scenario: NDJSON rows

- **WHEN** an NDJSON object is parsed
- **THEN** each non-blank line is one row and blank lines are skipped

#### Scenario: Parquet rows

- **WHEN** a Parquet object is parsed
- **THEN** each record is one row; strings, integers, floating-point numbers, booleans and nulls map to the
  matching JSON values, timestamps and dates map to ISO-8601 strings (with a zone only when the file
  says the time is UTC), lists map to arrays and groups map to objects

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

### Requirement: Bounded memory

The parse layer SHALL refuse an object larger than the CSV byte cap before parsing it, and SHALL refuse content whose
row count or cell count (rows times columns) exceeds the CSV row and cell caps. CSV SHALL be checked by the existing
CSV scan before any row is built. JSON and NDJSON SHALL have their JSON values counted without parsing, and SHALL be
refused before parsing when the count exceeds the JSON value budget the REST read path already applies; NDJSON SHALL
also stop reading at the first row past the row cap. Every refusal is the same curated error naming the format and the
limits.

The layer cannot bound bytes its caller already holds: a caller SHALL refuse an object over the byte cap before reading
it, and SHALL run the read and parse as an admitted large read.

#### Scenario: Object over the byte cap

- **WHEN** an object of any format is larger than the byte cap
- **THEN** the result is the limits error and no parse is attempted

#### Scenario: Rows over the row cap

- **WHEN** an NDJSON, JSON, CSV or Parquet object holds more rows than the row cap, within the byte cap
- **THEN** the result is the limits error

#### Scenario: Few rows but too many JSON values

- **WHEN** a JSON, NDJSON or Parquet object within the byte cap holds one row whose array holds more values than the
  JSON value budget
- **THEN** the result is the limits error

### Requirement: Parquet is decoded in isolation

A Parquet object SHALL be decoded in a separate short-lived process with its own fixed heap, stack and off-heap limits
and a wall-clock limit, never in the server process. Whatever a Parquet file makes that process do (run out of memory,
overflow its stack, crash, hang, or produce too much output) SHALL end in a curated error, SHALL leave the server
process running and able to serve the next read, and SHALL leave no process or temporary file behind. At most one such
process SHALL run at a time on an instance. Its output SHALL be size-limited while it is read and SHALL be counted and
capped like any untrusted JSON before it is parsed.

#### Scenario: A file that exhausts memory

- **WHEN** a Parquet object within the byte cap makes the decoder request more memory than its limit, heap or off-heap, in a
  value, a page or the footer
- **THEN** the result is the limits error and the server then parses a valid Parquet object

#### Scenario: A file that overflows the stack

- **WHEN** a Parquet object's schema nests deeply enough to overflow the decoder's stack
- **THEN** the result is a curated error and the server then parses a valid Parquet object

#### Scenario: A decoder that hangs or crashes

- **WHEN** the decoding process passes its wall-clock limit, or ends abnormally
- **THEN** it is no longer running, no crash file is left in the server's directory, and the result is a curated error

#### Scenario: Too much output

- **WHEN** the decoding process writes more than the output limit
- **THEN** it is stopped and the result is the limits error

#### Scenario: Two reads at once

- **WHEN** a Parquet object is parsed while another is being decoded on the same instance
- **THEN** the second waits a bounded time and then either decodes or returns a curated busy error, and two decoding
  processes never run together

### Requirement: The decoding process receives no secrets

The decoding process SHALL start with an empty environment: no environment variable of the server process SHALL be
passed to it. It SHALL receive only the object's bytes and the numeric limits.

#### Scenario: Environment of the decoding process

- **WHEN** the server process has environment variables set and starts a decoding process
- **THEN** the decoding process has none of them

### Requirement: Supported Parquet files

The parse layer SHALL read Parquet objects that are uncompressed or compressed with snappy, gzip or zstd, with version 1
or version 2 data pages, in the production runtime image as well as in development. A codec or feature that the reader
does not support SHALL produce a curated error saying so.

#### Scenario: Default writer output

- **WHEN** a Parquet object is written by pyarrow with default settings, uncompressed, snappy, gzip or zstd
- **THEN** it parses into the same rows

#### Scenario: Version 2 data pages

- **WHEN** a Parquet object is written with version 2 data pages, including a boolean column and nested optional fields
- **THEN** it parses into the same rows as the version 1 file with the same data

#### Scenario: Unsupported codec

- **WHEN** a Parquet object is compressed with brotli
- **THEN** the result is a curated unsupported-feature error

#### Scenario: Production image

- **WHEN** the decoding process runs in the built production image on snappy and zstd objects
- **THEN** it returns their rows

### Requirement: CSV memory is bounded by the header's width

Every CSV reader (upload, URL fetch, pipeline run, preview and the parse layer) SHALL hold no more cells per data line
than the header has columns, and SHALL refuse, with the existing CSV limits message, a header with more columns than
the cell cap, whether or not data rows follow. A data line longer than the header SHALL still be accepted.

#### Scenario: One very long data line

- **WHEN** a CSV with a one-column header holds a data line of several million commas
- **THEN** the row is the header's single column, and the line's other cells are never stored

#### Scenario: A very wide header with no rows

- **WHEN** a CSV holds only a header with more columns than the cell cap
- **THEN** it is refused with the CSV limits message

### Requirement: Existing CSV upload path unchanged

Apart from the bound above, adding the parse layer SHALL NOT change the rows, schema, limits or errors of the existing
CSV upload, CSV URL and CSV run paths.

#### Scenario: CSV run path rows are unchanged

- **WHEN** the same CSV bytes are read by the pipeline engine before and after this change
- **THEN** the rows are identical, including blank-to-null cells, padding of short rows and skipped blank lines
