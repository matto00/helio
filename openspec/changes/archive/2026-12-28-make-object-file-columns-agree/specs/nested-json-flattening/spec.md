## MODIFIED Requirements

### Requirement: A single-file object-storage preview shows the schema's columns
Schema inference (create, infer, refresh) and the preview of a `gcs` or `s3` source that reads one object SHALL use the rows a
run of that source reads: the first rows of the file up to the source's row cap, never a smaller sample. The inferred column
names, which nested objects are maps, and each column's type and nullability SHALL therefore be those of the run's rows. This SHALL
make no request beyond those a one-object read makes. The preview SHALL flatten its rows with the shared traversal, deciding which
nested objects are maps over those same rows. The keys of the previewed rows, taken together, SHALL
be exactly the inferred schema's column names, including a column that none of the shown rows holds, which SHALL be null. No
previewed value SHALL be a JSON object. At most 10 rows SHALL be shown. A file whose schema inference is refused by a limit on
nested names SHALL have its preview refused with the same limit text as a `422` that names the source.

When the file holds more rows than the row cap, the create response's `rowCapNotice` and the `readNotice` of `POST /api/sources/infer`
SHALL say that runs read only the first rows up to the cap and that a column that starts later is not listed. When it does not, neither SHALL be present.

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

#### Scenario: A column that starts after row 100
- **WHEN** a one-object source reads a JSON or NDJSON file of 150 rows and a nested field first appears in row 120
- **THEN** the schema at creation, the schema after a refresh, the preview and a run all have that column

#### Scenario: A nested object that changes shape after row 100
- **WHEN** a nested object looks like a struct in the first 100 rows and like a map over all 150
- **THEN** the schema, the preview and a run all have it as one column

#### Scenario: A column whose type changes after row 100
- **WHEN** a column holds numbers in the first 100 rows and text in a later one
- **THEN** the inferred type is string

#### Scenario: A CSV or Parquet column whose type changes after row 100
- **WHEN** a CSV column holds dates in the first 100 rows and text in a later one, or a Parquet column is null in the first 100 rows and a number later
- **THEN** the inferred type is that of the run's rows: string, and integer

#### Scenario: A file longer than the row cap
- **WHEN** a source with a row cap of 120 reads a file of 150 rows whose last rows hold a new column
- **THEN** the schema, the preview and a run all lack that column, and the create and infer responses say that rows past the cap, and columns that start there, are not read

#### Scenario: A file of exactly the row cap
- **WHEN** a source with a row cap of 120 reads a file of 120 rows
- **THEN** the create and infer responses carry no such notice

## ADDED Requirements

### Requirement: Object-storage refusals give advice a file's owner can follow
When a `gcs` or `s3` read (create, infer, refresh, preview or run; one object, a prefix, a pattern or the newest object) is refused because
of its nested names or its number of columns, the message SHALL NOT mention a root selector, which these sources do not have, and SHALL say
what can be changed: the names, the data or the row cap. The limits themselves, the `422` status, the `fetchError` in the create envelope and
the source's name in a run's error SHALL stay as they are. One source SHALL get the same text on every path;
the text differs by kind of source. REST refusals SHALL keep advising the root
selector, and the refusals of webhook deliveries SHALL NOT change. A refusal that judges the stored columns of several sources of any kind together MAY name it, as advice for REST and webhook sources only.
The same SHALL hold when a patch-set edit of one `gcs` or `s3` source is refused because its stored columns are too many to list at once.

#### Scenario: Nine same-hash names in one file
- **WHEN** a one-object source's rows, some of them past row 100, together hold nine nested names that share one hash code
- **THEN** create, infer, preview and a run each refuse it with one text that advises renaming columns and does not mention a root selector

#### Scenario: Nested names that are too long
- **WHEN** a file read as one object, or through a prefix, repeats very long nested names past the limit
- **THEN** infer, preview and a run refuse it with one text that advises shorter names, less nesting or a lower row cap

#### Scenario: Editing a very wide file source in a patch set
- **WHEN** a patch set renames a `gcs` source whose stored column list is too wide to hold
- **THEN** the refusal advises data with fewer fields and does not mention a root selector

#### Scenario: The same reply from a REST source
- **WHEN** a REST source answers the same rows
- **THEN** its refusal still advises setting the root selector
