# object-storage-refresh-mode Specification

## Purpose
What a refresh or run of a `gcs` or `s3` source reads again: the same object or objects, or only the newest object under its prefix or pattern.

## Requirements

### Requirement: A prefix or pattern source can read only its newest object
A `gcs` or `s3` config SHALL accept an optional `refreshMode` of `same` or `newest`. Absent and `same` SHALL mean the same:
every read reads the configured object, or every matching object, again. `same` SHALL be stored and returned as absent, and a
config stored before this capability SHALL re-encode byte for byte. `newest` SHALL be refused with `400` without
`objectMatch`, as SHALL any other value. A stored value that is neither SHALL fail every read, never be read as another mode.
With `newest`, a read SHALL read exactly one object: the newest of the objects `objectMatch` and `objectKey` match.

#### Scenario: A new export replaces the old one
- **WHEN** a `newest` source over `exports/` is refreshed or run after `exports/b.csv` was written later than `exports/z.csv`
- **THEN** its rows and columns are those of `exports/b.csv` only

#### Scenario: Newest needs something to choose from
- **WHEN** a source is created with `refreshMode: newest` and no `objectMatch`
- **THEN** the answer is `400` and nothing is stored

#### Scenario: The default is unchanged
- **WHEN** a source without `refreshMode` is read
- **THEN** it reads the same objects, in the same order and pinned the same way, as before this capability

### Requirement: Newest is one documented rule on every path
The newest object SHALL be the one whose content was written last (GCS `timeCreated`, S3 `LastModified`); of objects with
equal times, the one whose key is last in UTF-8 byte order. Keys ending in `/` and zero-byte objects SHALL NOT count. The
connection test, infer, create, refresh, preview, sample and a pipeline run SHALL select by this rule, for both vendors. The
object SHALL be read at the version the listing reported. If the newest object cannot be read as data (unknown extension with
no `format`, over the size cap, refused, changed since the listing), the read SHALL fail; another object SHALL NOT be read.

#### Scenario: Equal times
- **WHEN** `exports/a.csv` and `exports/b.csv` have the same time and no match is later
- **THEN** `exports/b.csv` is read

#### Scenario: An old file is uploaded again
- **WHEN** `exports/2026-01-01.csv` is written again after `exports/2026-12-24.csv`
- **THEN** `exports/2026-01-01.csv` is read

#### Scenario: Only metadata changed
- **WHEN** an older Cloud Storage object's metadata is changed after the newest object was written
- **THEN** the newest object by content is still read

#### Scenario: The newest object is not data
- **WHEN** no `format` is set and the newest match is `exports/readme.txt`
- **THEN** the read fails with a curated message and no object's content is requested

#### Scenario: No new object
- **WHEN** a `newest` source is refreshed and nothing was written since the last refresh
- **THEN** the same object is read, and the stored schema and the number of sources are unchanged

#### Scenario: Nothing under the prefix
- **WHEN** the complete listing holds no object that counts
- **THEN** the read fails with a curated message, never with zero rows

### Requirement: An older object is never read silently
A `newest` read SHALL examine every name the bucket lists under the prefix, however many match. If the store still names
another page after 10 pages, the read SHALL fail with a curated message that says to use a narrower prefix or pattern, and
SHALL request no object's content. If the listing gives a counted match no write time, or one that is not a valid UTC time,
the read SHALL fail with a curated message. A union read SHALL NOT need the time.

#### Scenario: The newest object is on the last allowed page
- **WHEN** the listing has exactly 10 pages and the newest match is on the tenth
- **THEN** it is read

#### Scenario: More names than one read covers
- **WHEN** the tenth page names an eleventh
- **THEN** the read fails and names the fix, also if no object matched so far

### Requirement: A failed refresh or run keeps what was there
In both modes a refresh SHALL replace the source's stored schema only after a complete, successful read, SHALL NOT create
another source, and on failure SHALL answer a curated error and leave the stored schema as it was. A failed run SHALL leave
the last successful run's output in place. Every read is a full reload: rows SHALL NOT be appended to those of an earlier
read, and no marker of what was read SHALL be kept.

#### Scenario: Refresh fails
- **WHEN** the store refuses the read during a refresh of a single-object, prefix or newest source
- **THEN** the answer is a curated `4xx` and the source's stored schema is unchanged

### Requirement: The owner can see which object was read
`GET /api/sources/:id/preview` of a `newest` source SHALL return `newestObject` with the object's `key` and `writtenAt`, and
SHALL omit it for every other source. The source detail panel SHALL offer Preview for `gcs` and `s3` sources and show that
key and time with the rows. The key SHALL NOT appear in an error message, a run record, a sample or a log line. The source
forms SHALL let the user choose the newest file for a prefix or pattern, and SHALL state the rule and the list permission.

#### Scenario: Preview names the file
- **WHEN** the owner previews a `newest` source in the source detail panel
- **THEN** the panel shows the rows, the file they came from and when it was written

#### Scenario: A run does not name it
- **WHEN** a pipeline over that source runs, or its read fails
- **THEN** neither the run record nor the error contains the object's key

### Requirement: The refresh mode of a saved source can be changed
The owner of a `gcs` or `s3` source SHALL be able to change `refreshMode` through the source config edit
(`source-config-edit`), under the rules create applies to the merged config: `newest` needs `objectMatch`, so an edit that
clears `objectMatch` on a `newest` source SHALL also clear `refreshMode` or be refused with `400`. `same` and `null` SHALL
both store the mode as absent.

#### Scenario: Switching to the newest file
- **WHEN** the owner of a prefix source patches `config: {refreshMode: "newest"}`
- **THEN** the mode is stored, and the schema, the preview and the next run are those of the newest matching object only

#### Scenario: One file cannot be newest
- **WHEN** the owner of a `newest` source patches `config: {objectMatch: null}` alone
- **THEN** the answer is `400` and the stored config is unchanged
