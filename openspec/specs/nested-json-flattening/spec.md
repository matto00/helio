# nested-json-flattening Specification

## Purpose
Defines the single bounded traversal that enumerates a JSON object's leaf values as dot-separated paths, and
the guarantee that a data source's advertised field schema and its materialised rows are both derived from
that one traversal — so a nested field present in one is necessarily present in the other.

**Known limitation (design.md D9), documented here per that decision:** a dotted column produced by this
traversal (e.g. `stats.pts_ppr`) cannot be referenced from either surface that runs expressions through
`ExpressionEvaluator` — pipeline `compute`/`filter` steps, and source computed fields
(`SourceService.applyComputedFields`) — because the evaluator's tokenizer does not admit `.` in an
identifier. Key-addressed steps (`select`, `lookup`, `sort`, `dedupe`, `rename`) are unaffected and address a
dotted column exactly like any other key. The documented workaround is a `rename` step (or, for source
computed fields, a field override) mapping the dotted column to a plain identifier before it needs to appear
in an expression. Admitting `.` into the expression lexer is out of scope here and is filed as a follow-up
ticket (see the PR body).

## Requirements

### Requirement: Shared leaf traversal over nested JSON objects
The system SHALL provide one traversal that, given a JSON object, enumerates its leaves as
`(dotted path, leaf value)` pairs. A nested object contributes no leaf of its own; it contributes its
descendants' leaves, each keyed by the dot-joined path from the root. Every value that is not an object is a
leaf. Schema inference, row materialisation, and source preview SHALL all be derived from this traversal, so that
for any input object the set of field names in the inferred schema is exactly the set of column keys in the
materialised row, and exactly the set of keys shown in preview.

#### Scenario: Nested object contributes dotted leaves, not itself
- **WHEN** the traversal is applied to `{"player": {"first_name": "Malik", "last_name": "Davis"}}`
- **THEN** it yields exactly the paths `player.first_name` and `player.last_name`, and no path `player`

#### Scenario: Multiple levels of nesting
- **WHEN** the traversal is applied to `{"player": {"metadata": {"rookie_year": "2022"}}}`
- **THEN** it yields exactly the path `player.metadata.rookie_year`

#### Scenario: Top-level scalars are unchanged
- **WHEN** the traversal is applied to `{"player_id": "8800", "team": "DAL"}`
- **THEN** it yields exactly the paths `player_id` and `team`, with their original values

#### Scenario: Schema and rows agree on the same input
- **WHEN** a schema is inferred from a nested JSON object and a row is materialised from that same object
- **THEN** the set of inferred field names equals the set of row column keys

#### Scenario: Source preview agrees with schema and rows
- **WHEN** a source's preview rows are produced for a response containing nested objects
- **THEN** the preview's column keys are the same dotted keys as the inferred schema and the executed rows,
  and no preview column holds a nested object

#### Scenario: An empty nested object contributes no columns
- **WHEN** the traversal is applied to `{"a": 1, "meta": {}}`
- **THEN** it yields only the path `a`, and the inferred schema likewise has no `meta` field

### Requirement: Arrays terminate traversal as leaves
An array value SHALL be a leaf regardless of its element types — both an array of scalars and an array of
objects. The traversal SHALL NOT descend into array elements and SHALL NOT generate index-bearing paths. A
leaf array's materialised row value SHALL be its compact JSON text, and its inferred type SHALL be the string
type, so schema and row agree.

#### Scenario: Array of scalars is a single leaf
- **WHEN** the traversal is applied to `{"tags": ["a", "b"]}`
- **THEN** it yields exactly the path `tags`, and no `tags.0` path

#### Scenario: Array of objects is a single leaf
- **WHEN** the traversal is applied to `{"games": [{"pts": 1}, {"pts": 2}]}`
- **THEN** it yields exactly the path `games`, and no `games.0.pts` path

#### Scenario: Array inside a nested object is still a leaf at its dotted path
- **WHEN** the traversal is applied to `{"stats": {"weeks": [1, 2, 3], "pts_ppr": 33.7}}`
- **THEN** it yields exactly the paths `stats.weeks` and `stats.pts_ppr`

#### Scenario: Leaf array materialises as JSON text typed as string
- **WHEN** a row is materialised from `{"tags": ["a", "b"]}` and a schema is inferred from it
- **THEN** the row's `tags` value is the JSON text `["a","b"]` and the inferred `tags` field is the string type

### Requirement: Bounded traversal depth
The traversal SHALL apply a fixed maximum nesting depth. An object encountered at the depth bound SHALL be
treated as a leaf rather than descended into, identically in schema inference and row materialisation, so the
two remain in agreement at and beyond the bound. The traversal SHALL NOT fail, truncate the row, or raise an
error on input nested more deeply than the bound.

#### Scenario: Nesting within the bound is fully expanded
- **WHEN** an object nested less deeply than the bound is traversed
- **THEN** every scalar leaf is reachable at its full dotted path

#### Scenario: An object at the depth bound becomes a leaf
- **WHEN** an object nested more deeply than the bound is traversed
- **THEN** the subtree at the bound yields a single leaf whose row value is its compact JSON text and whose
  inferred type is the string type, and no deeper path is generated

#### Scenario: Over-deep input does not error
- **WHEN** a source returns objects nested far beyond the bound
- **THEN** rows are still materialised and the schema is still inferred, with no failure and no dropped
  top-level column

### Requirement: Deterministic dotted-key collision resolution
When a literal key containing a dot collides with a path generated from nesting (for example a key `a.b`
alongside an object `a` containing key `b`), the traversal SHALL resolve the collision deterministically, and
schema inference and row materialisation SHALL resolve it the same way, so the two never disagree about which
value a column holds.

#### Scenario: Literal dotted key and generated path collide
- **WHEN** an object contains both a literal key `a.b` and an object `a` containing key `b`
- **THEN** exactly one `a.b` column exists, the inferred schema and the materialised row select the same one
  of the two values, and the outcome is stable across repeated runs on the same input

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

A webhook source that adds deliveries (see `incremental-source-sync`) is the one exception, on read: each delivery is one batch for
this limit when it is accepted, and a preview or run over the stored rows, which flattens them by the shape recorded at
acceptance, SHALL NOT apply the limit to their total (also after a switch back to `replace`, until the next delivery). The repeated
name text is instead counted into the memory a read of those rows claims.

#### Scenario: Deliveries within the limit one by one and over it together
- **WHEN** a source in `incremental` mode holds several deliveries, each within the limit, whose repeated name text together is over it
- **THEN** a preview and a run read them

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

### Requirement: REST and webhook previews show the schema's columns
The preview of a REST source SHALL have exactly the columns schema detection finds in the same response, and SHALL be made from one
read of the source, with no request beyond it. The preview of a webhook source SHALL have every column of its stored schema, in both
sync modes, including a column held only by rows that are not shown or that were dropped. A column none of the shown rows holds SHALL be
null in the first shown object row. At most 10 rows SHALL be shown, and a source with no rows SHALL preview none. An element of a REST
response that is not an object SHALL be shown as it is and adds no column; when every shown element is such, no column is added. No previewed column SHALL hold a JSON object: an object the
schema keeps as one column SHALL be its JSON text.

The columns SHALL be in the order of the schema: in the reply, the keys of each row and the first object row holding every column; and on
the source page. A column that the page's saved schema does not have SHALL follow the ones it has.

#### Scenario: A REST column that starts after the shown rows
- **WHEN** a REST source answers 12 rows and the nested field `address.zip` first appears in row 11
- **THEN** the preview shows 10 rows and has the columns of the schema and of a run, `address.zip` being null, after one request

#### Scenario: A webhook column that starts after the shown rows
- **WHEN** a webhook source in `replace` mode holds a delivery of 12 rows and a nested field first appears in row 11
- **THEN** the preview, the stored schema and a run have the same columns

#### Scenario: A column only older deliveries hold
- **WHEN** a webhook source in `incremental` mode holds an old delivery with a column `a.old` and 10 newer rows without it
- **THEN** the preview shows the 10 newest rows and has `a.old`, with null

#### Scenario: A map stays one column
- **WHEN** a REST response's nested object is one column in the schema
- **THEN** the preview has that one column, holding JSON text

#### Scenario: A saved schema older than the data
- **WHEN** a REST source answers a column its saved schema does not have
- **THEN** the preview has it, after the columns the saved schema has on the source page

#### Scenario: Order
- **WHEN** a source has the columns `Zip`, `a10`, `a2` and `age`
- **THEN** the source page lists them in the preview in the same order as in its schema

#### Scenario: A Google Sheets range
- **WHEN** a `header_row` source is previewed
- **THEN** it has the columns of its header row, a blank cell being null
