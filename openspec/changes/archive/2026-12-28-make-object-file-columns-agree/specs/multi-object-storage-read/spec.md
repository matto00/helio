## MODIFIED Requirements

### Requirement: Fan-out is bounded and truncation is explicit
One read SHALL cover at most 200 objects, 64 MiB of listed object sizes and 10 list pages of at most 1,000 names, SHALL never
hold more object bytes at once than a single-object read may, SHALL refuse an object over the single-object size cap, and
SHALL end within the same total deadline as a single-object read. With `refreshMode: newest` the object-count and total-size bounds and
the report of objects left out SHALL NOT apply: one object is read, and reaching the page bound fails the read
(`object-storage-refresh-mode`); every other bound here still applies. Matching objects left out by a bound SHALL be reported as
truncation; rows left out by the row cap SHALL be reported as the row cap already is. `POST /api/sources/infer` of such a
config SHALL return an optional `readNotice` string when the read left rows or objects out (the text create gives as
`rowCapNotice`), and SHALL omit it otherwise. The same field on infer of
a one-object config says when the file holds more rows than the row cap (`nested-json-flattening`); every other source kind SHALL omit it.

#### Scenario: Infer says what it left out
- **WHEN** infer is called for a prefix without `refreshMode: newest` that matches 201 objects
- **THEN** the response carries the fields and a `readNotice` that says matching objects may have been left out, with no total

#### Scenario: More objects than the limit
- **WHEN** 201 objects match and `refreshMode` is not `newest`
- **THEN** the first 200 in key order are read, and create and a run both report that objects were left out

#### Scenario: Exactly at the limit
- **WHEN** 200 objects match and nothing else does, and `refreshMode` is not `newest`
- **THEN** all are read and no truncation is reported

#### Scenario: The row cap stops the read early
- **WHEN** the first two objects already hold more rows than the row cap
- **THEN** no later object is parsed or adds rows or columns, no request is made for an object more than 7 places behind the
  one that filled the cap, and the run reports the row cap truncation

#### Scenario: A failing object behind the stop
- **WHEN** the second object fills the row cap and the fifth, requested at the same time, answers `412`
- **THEN** the read succeeds, exactly as when the objects are read one by one

#### Scenario: A bucket with a very large number of names
- **WHEN** every list page names another page
- **THEN** no more than 10 list requests are made
