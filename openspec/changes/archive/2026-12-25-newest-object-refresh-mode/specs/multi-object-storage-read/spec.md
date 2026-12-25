## MODIFIED Requirements

### Requirement: Matching objects become one row set in key order
Unless `refreshMode` is `newest` (`object-storage-refresh-mode`), the read SHALL list the bucket under the text before the
first wildcard, take the matching objects in ascending UTF-8 byte
order of their keys, parse each through the object-format layer (the explicit `format` for all, else each key's extension),
and return their rows in that order. Keys ending in `/` and zero-byte objects SHALL be skipped. Create, infer, refresh,
preview, sample and a pipeline run SHALL see the same rows and columns, and the stored schema SHALL be inferred over the
rows a run reads, not over the first object only.

#### Scenario: Like-shaped objects
- **WHEN** a prefix matches three CSV objects with the same header
- **THEN** the source has that header's columns and the rows of all three, in key order, on every path

#### Scenario: Placeholders are ignored
- **WHEN** the prefix also covers a `exports/` folder key and a zero-byte `_SUCCESS`
- **THEN** neither is read and neither is an error

#### Scenario: A file that is not data
- **WHEN** no `format` is set and a matching key ends in `.txt`
- **THEN** the read is refused with a curated message that suggests setting the format or a narrower pattern

#### Scenario: Nothing matches
- **WHEN** no listed object matches
- **THEN** the read fails with a curated message, never with zero rows

### Requirement: Listing asks for its own permission and says so
A list request SHALL use only the source's own stored key, pass the egress guard, and be made only while the vendor's flag
is on for the owner. A refused listing SHALL give a curated message naming the missing permission (`storage.objects.list`
or `s3:ListBucket`). Single-object sources SHALL NOT need it. The connection test SHALL list, then read the metadata of the
first matching object, or of the newest one when `refreshMode` is `newest`. The source forms SHALL state the permission when
a prefix or pattern is chosen, and SHALL show the create response's `rowCapNotice` as the other source forms do.

#### Scenario: A key that may read but not list
- **WHEN** the store answers `403` to the list request
- **THEN** the test, create and run report the missing list permission, with no key, signature or upstream text

### Requirement: Fan-out is bounded and truncation is explicit
One read SHALL cover at most 200 objects, 64 MiB of listed object sizes and 10 list pages of at most 1,000 names, SHALL never
hold more object bytes at once than a single-object read may, SHALL refuse an object over the single-object size cap, and
SHALL end within the same total deadline as a single-object read. With `refreshMode: newest` the object-count and total-size bounds and
the report of objects left out SHALL NOT apply: one object is read, and reaching the page bound fails the read
(`object-storage-refresh-mode`); every other bound here still applies. Matching objects left out by a bound SHALL be reported as
truncation; rows left out by the row cap SHALL be reported as the row cap already is. `POST /api/sources/infer` of such a
config SHALL return an optional `readNotice` string when the read left rows or objects out (the text create gives as
`rowCapNotice`), and SHALL omit it otherwise and for every other source kind.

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
