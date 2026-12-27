# dataset-schema-validation Specification

## Purpose
Defines the declared-field model for `dataset`-kind sources and the write-time validation contract
that every writer of `dataset_rows` must satisfy so the declared schema stays authoritative.

## Requirements

### Requirement: A dataset's declared schema carries name, type, required, and default per field
The backend SHALL model a dataset source's declaration as an ordered list of fields, each with a
`name` (string), a `type` drawn from the canonical `DataFieldType` set (`string`, `integer`,
`float`, `boolean`, `timestamp`, `string-body`, `binary-ref`), a `required` boolean, and an
optional `default` value whose JSON shape matches `type`. A caller-supplied non-canonical type
synonym (e.g. `"double"`, `"number"`, `"long"`, `"date"`) SHALL be normalized to its canonical form
before being persisted, exactly as `DataFieldType`'s existing normalization already does for other
source kinds.

#### Scenario: A caller-declared "double" field is stored as canonical "float"
- **WHEN** a dataset source is created or its schema is set with a field declared `type: "double"`
- **THEN** the persisted declaration stores that field's type as `"float"`, and it is retrievable
  and validated against as `float`, not `double`

#### Scenario: A field with no explicit required flag defaults to not required
- **WHEN** a dataset field declaration omits `required`
- **THEN** the persisted declaration treats that field as `required: false`

### Requirement: A row write is validated against the dataset's declared schema before persisting
The backend SHALL validate every row written to `dataset_rows` (on dataset create with initial
rows, and on dataset refresh/replace) against the owning source's declared schema before the write
commits. A value that could not be read back is refused first, for every type, by the requirement "A
dataset write refuses a value that cannot be read back" and with its own reasons. Of the values that
can be read back, per declared type, a value is valid when: `string`/`string-body` is any JSON string;
`integer` is a JSON number with an integral value; `float` is any JSON number (integral or not);
`boolean` is a JSON boolean; `timestamp` is a JSON string parseable as ISO date-time, ISO local
date-time, ISO local date, or `MM/dd/yyyy`; `binary-ref` is any JSON object. A value whose JSON
shape does not satisfy its field's declared type SHALL be rejected with a field-level error
identifying the field name and the mismatch — never silently coerced (e.g. a numeric string is
never coerced into a number, a non-integral number is never truncated into an integer). A field
value is "missing" when the row has no value at that field's position, or the value is JSON
`null`. A row missing a value for a field declared `required: true` with no `default` SHALL be
rejected with a field-level error identifying the missing field. A row with more values than the
declaration has fields SHALL be rejected with a row-level error, checked first for that row (before
any per-field check on that row, since a length mismatch means positional alignment cannot be
trusted). The entire write SHALL be rejected (no partial persistence) when any row fails
validation.

#### Scenario: A wrong-typed value is rejected, not coerced
- **WHEN** a row write supplies the string `"12"` for a field declared `type: "integer"`
- **THEN** the write is rejected with a field-level error naming that field, and no row is
  persisted from that write; the reason portion of that field-level error is exactly
  `"expected integer, got string"` (the pinned template is `"expected <declaredType>, got
  <actualKind>"`, where `<actualKind>` is one of `string`, `number`, `boolean`, `object`, `array`,
  or `null`, using the declared type's canonical wire name and the JSON value's kind, not its
  Scala runtime type). This is the ONE reason template used for every type mismatch this requirement
  describes — a non-integral number given to an `integer` field and an unparseable string given to
  a `timestamp` field use this exact same template (`"expected integer, got number"` /
  `"expected timestamp, got string"`), never a differently-worded explanation, so a caller
  (including HEL-1077) can rely on one literal shape for every type-mismatch reason.

#### Scenario: A non-integral number is rejected for an integer field
- **WHEN** a row write supplies the number `1.5` for a field declared `type: "integer"`
- **THEN** the write is rejected with a field-level error naming that field, and the reason portion
  is exactly `"expected integer, got number"` (the same pinned template as any other type
  mismatch — a non-integral number is not a distinct wording)

#### Scenario: A whole number is accepted for a float field
- **WHEN** a row write supplies the number `3` for a field declared `type: "float"`
- **THEN** the write succeeds and the field's persisted value is `3`

#### Scenario: A bare date string is accepted for a timestamp field
- **WHEN** a row write supplies the string `"2026-01-01"` for a field declared `type: "timestamp"`
- **THEN** the write succeeds

#### Scenario: An unparseable string is rejected for a timestamp field
- **WHEN** a row write supplies the string `"not-a-date"` for a field declared `type: "timestamp"`
- **THEN** the write is rejected with a field-level error naming that field, and the reason portion
  is exactly `"expected timestamp, got string"` (the same pinned template as any other type
  mismatch — an unparseable string is not a distinct wording)

#### Scenario: A missing required field with no default is rejected
- **WHEN** a row write omits a value (absent or `null`) for a field declared `required: true` with
  no `default`
- **THEN** the write is rejected with a field-level error naming that field, and no row is
  persisted from that write

#### Scenario: A missing required field with a default is filled, not rejected
- **WHEN** a row write omits a value (absent or `null`) for a field declared `required: true` with
  a `default`
- **THEN** the write succeeds and the persisted row carries the field's `default` value

#### Scenario: A missing optional field with no default is accepted as absent
- **WHEN** a row write omits a value (absent or `null`) for a field declared `required: false` with
  no `default`
- **THEN** the write succeeds and the persisted row has no value (JSON `null`) for that field

#### Scenario: A row with extra trailing values is rejected
- **WHEN** a row write supplies more values than the declaration has fields
- **THEN** the write is rejected with a row-level error, and no row is persisted from that write

### Requirement: Validation failures produce a single pinned error message, not a new response envelope
The backend SHALL surface every rejected write as an HTTP `400` whose body message is built from
one or more of the following, joined with `"; "` in row-then-field order, with no new error
response shape introduced beyond the existing single-`message` error body: a field-level failure
as `"row <rowIndex>: field '<name>' — <reason>"`; a missing-required failure as `"row <rowIndex>:
field '<name>' is required"`; a row-length failure as `"row <rowIndex>: expected <N> fields, got
<M>"`.

#### Scenario: A single field failure produces the pinned message format
- **WHEN** row 0's `age` field fails validation because it is required and missing
- **THEN** the `400` response body's message is exactly `"row 0: field 'age' is required"`

### Requirement: A declared field's default value must itself satisfy its declared type
The backend SHALL validate a field's `default` value against that field's own declared type at the
time the schema is declared (create or refresh), using the same per-type acceptance rules as row
validation.

#### Scenario: A default value of the wrong type is rejected at declaration time
- **WHEN** a dataset schema declares a field `type: "integer"` with `default: "not-a-number"`
- **THEN** the declaration is rejected with a field-level error naming that field, before any row
  is validated or persisted; the `400` response body's message is exactly `"field 'age' — default
  expected integer, got string"` for a field named `age` (the pinned template is `"field '<name>'
  — default <reason>"`, where `<reason>` is the same per-type reason template row validation uses,
  e.g. `"expected integer, got string"`) — this format has no `row <rowIndex>` prefix because a
  default is checked at declaration time, before any row exists

### Requirement: A dataset write refuses a value that cannot be read back
Every write into a `dataset` source (create, refresh, append, replace, row edit, form submission, pipeline write) SHALL
be refused with a `400` (for a pipeline write, a failed run) when a cell holds a value the store could not hand back
unchanged, or that has no finite double-precision form. At any depth inside a cell, that is:
- a string or an object's name holding U+0000, U+FFFF or an unpaired surrogate. This SHALL be the same rule a webhook
  delivery is checked by.
- a number larger in magnitude than the largest double (`1e309`), or more than 400 characters long when written out in
  full (`1e-500`).

A cell filled from a declared default SHALL be checked the same way. The message SHALL use the pinned row template,
naming the row and the field. It SHALL NOT quote the value. Nothing of the refused write SHALL be stored. The check SHALL
take no more time or memory for a number with an extreme exponent than for any other. Every value a write accepts SHALL
read back equal through the row list and the preview; a pipeline run SHALL read a number as its nearest double.

#### Scenario: U+FFFF in an appended row
- **WHEN** rows are appended and row 1's `note` cell holds U+FFFF
- **THEN** the response is `400` with the message `row 1: field 'note' — contains a character that cannot be stored
  (U+0000, U+FFFF or an unpaired surrogate)`, and the stored rows are unchanged

#### Scenario: An extreme number in a new dataset
- **WHEN** a dataset is created with `1e500` or `1e309` in row 0's `amount` cell
- **THEN** the response is `400` naming row 0 and `amount` without the number, and no source is created

#### Scenario: An extreme number inside an object cell
- **WHEN** a row is written whose `binary-ref` cell is `{"sizeBytes": 1e500}`
- **THEN** the response is `400` naming the row and the field

#### Scenario: Numbers in a double's range are accepted
- **WHEN** a cell holds `1.7976931348623157e308` or `5e-324`
- **THEN** the write succeeds, and the row list, the preview and a pipeline run read the same number

#### Scenario: A form submission
- **WHEN** a form's text field is submitted with U+FFFF in it
- **THEN** the submission is refused as a field error on that field and no row is added

#### Scenario: The character sent raw, as a browser sends it
- **WHEN** a dataset create, refresh, append, replace, row edit, schema change or form submission (with or without a file)
  carries U+FFFF as the raw character in its JSON, up to 1,000 times
- **THEN** the answer is the same as for the escaped form

#### Scenario: A form submission with a file whose values are not JSON
- **WHEN** the `values` part of a multipart form submission is not a JSON object
- **THEN** the response is `400`, and no log line holds the submitted text

#### Scenario: A number whose exponent is in the billions
- **WHEN** a cell holds `1e2000000000`
- **THEN** the write is refused with a `400` as fast as any other refusal

#### Scenario: A default stored before the check
- **WHEN** a field's stored default holds U+FFFF and a row is appended without that field
- **THEN** the write is refused naming the row and the field, and it succeeds after a schema change replaces the default

### Requirement: A dataset's declaration refuses names and defaults that cannot be read back
Creating, refreshing or changing the schema of a `dataset` source SHALL be refused with a `400` when a field's `default`
could not be read back, with the message `field '<name>' — default <reason>`, or when a field's name holds U+0000,
U+FFFF or an unpaired surrogate, with a message that gives the field's position and does not quote the name. A default
that is accepted SHALL read back equal everywhere the declaration is stored or copied, a long number included.

#### Scenario: A name holding U+FFFF
- **WHEN** a dataset is created whose second field's name holds U+FFFF
- **THEN** the response is `400` saying that field 2's name contains a character that cannot be stored, and no source is
  created

#### Scenario: A long number as a default
- **WHEN** a field is declared with the default `1e150`
- **THEN** the declaration is stored, and the schema, the rows and the source list still read

#### Scenario: Undoing a change that created such a dataset
- **WHEN** an applied patch set created a dataset with the default `1e150` and it is undone
- **THEN** the undo succeeds as it does for any other default

#### Scenario: A form over a long number
- **WHEN** a form field's initial value or option is `1e150`
- **THEN** the form is stored and the dashboard still reads
