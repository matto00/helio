# request-name-limits Specification

## Purpose
Bounds the names a caller chooses in a request body (config map keys, column-name lists, row object keys) so that names
picked to share one `String` hash code cannot make the backend spend quadratic CPU on a write, a read or a run.

## Requirements

### Requirement: Writes refuse too many caller-chosen names with one hash code

A request that writes or validates a caller-chosen name collection SHALL be refused, with the status that route already answers for an invalid config or body (`400`, or `422` on the
step-config write routes that answer config problems with `422`: step create, update, duplicate, patch sets, pipeline
create and proposals), when that collection holds
more than 8 different names (the same limit as names read from a source) whose `String` hash codes are equal. The
collections covered are at least: a REST source's `headers` and `parameters`, source `fieldOverrides` names, the keys
and target names of `rename` and `cast` configs, every step config's column-name lists, an Output's `fieldMapping`,
every object key and string value of a step config (including the step configs of a draft preview), a dataset's
declared schema (at create and at schema edit), a form panel's field names, the row objects of a draft-preview frame,
and the same
collections inside pipeline proposals, patch sets and the assistant's proposal tools. The refusal SHALL use the error
body that route already uses for its other validation errors, and its message SHALL NOT contain any of the names.

#### Scenario: Nine same-hash header names are refused
- **WHEN** a client creates a REST source whose `headers` hold 9 different names with one hash code
- **THEN** the response is `400` with the route's usual error body, and the message quotes none of the names

#### Scenario: Eight same-hash names are accepted
- **WHEN** a client creates the same source with 8 such names
- **THEN** the source is created exactly as before this capability

#### Scenario: A rename config with too many same-hash target names is refused
- **WHEN** a client adds a `rename` step whose new names include 9 different names with one hash code
- **THEN** the response is `422` with the same `{message}` error body as other step-config write errors, the message
  quotes none of the names, and nothing is stored

#### Scenario: Duplicating a legacy step with too many same-hash names is refused
- **WHEN** a client duplicates a stored step whose config already holds 9 different names with one hash code
- **THEN** the response is `422` with the `{message}` error body and no copy is stored, while the original step still
  reads and runs

#### Scenario: Ordinary rename order is unchanged
- **WHEN** a client adds a `rename` step of 5 or more ordinary entries that include a chain and a swap
- **THEN** the step's output rows are exactly what they were before this capability

### Requirement: Request names cost time in step with their number

Decoding, validating, storing and later reading a request's name collections SHALL cost time in step with the number
of names (times a logarithm), whatever the names are, both for names sharing one hash code and for different hash codes
sharing a hash-table bucket. Reading a config stored before this capability SHALL NOT start failing because of its
names.

#### Scenario: A refused body is refused quickly
- **WHEN** a client sends 16,000 different names with one hash code in any covered collection
- **THEN** the request is refused, with that route's status, using far less CPU than building a hashed map of those names (the ticket's
  0.9 s)

#### Scenario: A stored config with such names still reads, quickly
- **WHEN** a step or source config already stored with 16,000 same-hash names is read, analyzed, run or restored by an
  undo
- **THEN** it is decoded without a refusal, in far less CPU than building a hashed map of those names

#### Scenario: Ordinary requests are unchanged
- **WHEN** any existing request with ordinary names is sent
- **THEN** its response is exactly the same as before this capability

### Requirement: Dashboard and panel ids a caller chooses follow the name limit

The limit on caller-chosen names (at most 8 different names with one hash code) SHALL also cover, each as one
collection per request: the ids of a dashboard import (panel ids, layout item ids of every breakpoint and group member
ids together), the item ids of a dashboard layout write or layout repair (as stored, so without surrounding spaces, all breakpoints
together), and the ids of one panel's output controls.
A request over the limit SHALL be answered `400` with that route's usual error body, SHALL store nothing, and its message
SHALL NOT contain any of the ids.

#### Scenario: An import over the limit
- **WHEN** a client imports a snapshot whose ids are over the limit
- **THEN** the response is `400`, nothing is stored, and the message quotes none of the ids

#### Scenario: An import at the limit
- **WHEN** a client imports a valid snapshot whose ids are exactly at the limit
- **THEN** the dashboard is created as before

#### Scenario: A layout write over the limit
- **WHEN** a client sends a layout whose item ids are over the limit to the layout write or layout repair route
- **THEN** the response is `400` and the stored layout is unchanged
