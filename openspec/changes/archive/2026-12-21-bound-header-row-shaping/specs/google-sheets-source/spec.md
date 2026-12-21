## MODIFIED Requirements

### Requirement: Header-row row shape

A REST source config SHALL accept an optional `rowShape` of `"header_row"`; any other value MUST be a `400`. With
`header_row`, the value at the root selector MUST be an array of arrays: the first array names the columns and
each later array becomes one row object keyed by those names. A header cell that is a string is used trimmed; a number
or boolean is used as its plain text (`2024` → `"2024"`, `true` → `"true"`); `null`, an object or an array is invalid;
every name MUST be non-empty and unique. In a row, a missing trailing cell becomes `null` and a cell past the last column ignored. An empty array, a header row with no cells, or
a root selector whose last segment is absent from an object (Google omits `values` for an empty range), yields zero
rows. A body of another shape or an invalid header row MUST be a curated read error naming the problem. Column count,
name length and total cells are bounded, and only the rows the row cap allows are built (see `source-read-limits`); an
error that echoes a column name MUST show at most its first 100 characters. `rowShape`
together with `pagination` MUST be a `400` (each page would start with a header). A source without `rowShape` MUST
read exactly as before.

#### Scenario: Short rows

- **WHEN** the values are `[["name","qty"],["a",1],["b"]]`
- **THEN** the rows are `{"name":"a","qty":1}` and `{"name":"b","qty":null}`

#### Scenario: Numeric header cells

- **WHEN** the values are `[[2023,2024],[1,2]]`
- **THEN** the row is `{"2023":1,"2024":2}`

#### Scenario: Row shape survives an unrelated edit

- **WHEN** the owner changes only `rowCap` on a source with `rowShape: "header_row"`
- **THEN** the stored config still has `rowShape: "header_row"` and reads still return row objects

#### Scenario: Duplicate header

- **WHEN** the header row is `["id","id"]`
- **THEN** the read fails with a message naming the duplicate column `id`
