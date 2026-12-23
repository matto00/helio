## MODIFIED Requirements

### Requirement: Header-row row shape

A REST source config SHALL accept an optional `rowShape` of `"header_row"`; any other value MUST be a `400`. With
`header_row`, the value at the root selector MUST be an array of arrays: the first array names the columns and
each later array becomes one row object keyed by those names. A header cell that is a string is used trimmed; a number
or boolean is used as its plain text (`2024` → `"2024"`, `true` → `"true"`); `null`, an object or an array is invalid;
every name MUST be non-empty and unique. In a row, a missing trailing cell becomes `null`, a cell that is exactly the
empty string `""` (Google's blank cell inside a row) becomes `null`, and a cell past the last column is ignored; every
other cell, a whitespace-only string included, keeps its JSON value. A column whose only blanks are such cells is
therefore inferred nullable with the type of its non-blank cells. An empty array, a header row with no cells, or
a root selector whose last segment is absent from an object (Google omits `values` for an empty range), yields zero
rows. A body of another shape or an invalid header row MUST be a curated read error naming the problem. Column count,
name length and total cells are bounded, and only the rows the row cap allows are built (see `source-read-limits`); an
error that echoes a column name MUST show at most its first 100 characters. `rowShape`
together with `pagination` MUST be a `400` (each page would start with a header). A source without `rowShape` MUST
read exactly as before, a `""` value included.

#### Scenario: Short rows

- **WHEN** the values are `[["name","qty"],["a",1],["b"]]`
- **THEN** the rows are `{"name":"a","qty":1}` and `{"name":"b","qty":null}`

#### Scenario: Blank cell inside a row

- **WHEN** the values are `[["name","qty","note"],["a","",1],["b",2,"x"]]`
- **THEN** the rows are `{"name":"a","qty":null,"note":1}` and `{"name":"b","qty":2,"note":"x"}`, and the inferred
  `qty` field is an integer and nullable

#### Scenario: Mixed-type column matches the REST path

- **WHEN** a header-row column holds `1`, `"two"` and `3`
- **THEN** its inferred type and nullability equal those inferred for the same values read as row objects by a REST
  source without `rowShape`

#### Scenario: Numeric header cells

- **WHEN** the values are `[[2023,2024],[1,2]]`
- **THEN** the row is `{"2023":1,"2024":2}`

#### Scenario: Row shape survives an unrelated edit

- **WHEN** the owner changes only `rowCap` on a source with `rowShape: "header_row"`
- **THEN** the stored config still has `rowShape: "header_row"` and reads still return row objects

#### Scenario: Duplicate header

- **WHEN** the header row is `["id","id"]`
- **THEN** the read fails with a message naming the duplicate column `id`

## ADDED Requirements

### Requirement: Sheets source refresh

Refreshing a Sheets source SHALL re-read its stored tab and range in full and replace the source's stored
`inferred_schema` in place: the source stays one row, with no second source or schema record. A refresh whose read
fails MUST answer a curated error and MUST leave the stored `inferred_schema` exactly as it was. A refresh of a range
Google now answers with no `values` MUST store an empty schema and answer no error. An omitted or blank `tab` stays a
`400` naming `tab` on create; no tab is ever defaulted.

#### Scenario: Refresh replaces the schema

- **WHEN** a Sheets source was created from a sheet whose columns were `name, qty` and the sheet now has `name, qty, region`
- **THEN** refresh answers the source with the three fields, the stored `inferred_schema` holds them, and the owner
  still has exactly one source

#### Scenario: Failed refresh keeps the prior schema

- **WHEN** Google answers the refresh read with an error
- **THEN** refresh answers a curated error and the stored `inferred_schema` is unchanged

#### Scenario: Refresh of an emptied range

- **WHEN** Google answers the refresh read with no `values` key
- **THEN** refresh answers no error and the stored `inferred_schema` is empty

#### Scenario: Omitted tab

- **WHEN** a Sheets source is created with no `tab` or a blank one
- **THEN** the answer is `400` naming `tab` and no source is saved
