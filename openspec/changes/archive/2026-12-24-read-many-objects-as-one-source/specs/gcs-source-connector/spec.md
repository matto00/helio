## MODIFIED Requirements

### Requirement: A gcs source names one object and the user's own key
A `gcs` source SHALL be created through `POST /api/sources` with `type: "gcs"` and a config of `bucket`, `objectKey`,
an optional `objectMatch` (`prefix` or `glob`; then `objectKey` is a prefix or pattern and the source reads every matching
object, see `multi-object-storage-read`), an optional `format` (`csv`, `json`, `ndjson`, `parquet`; else the key's extension
decides), an optional `rowCap`, and `serviceAccountKey` (the full Google service-account JSON key). The bucket SHALL follow
GCS bucket naming (lowercase letters, digits, `-`, `_`, `.`; starts and ends with a letter or digit; 3 to 63 characters, or
up to 222 for a dotted name whose dot-separated parts are each at most 63); the object key SHALL
be non-empty and at most 1,024 UTF-8 bytes. A key that is not a standard Google service-account key (wrong type,
missing email or private key, or a token endpoint or universe domain other than Google's) SHALL be refused with `400`
and a message that quotes none of the input. Creating the source SHALL read the object (or the matching objects), infer its
schema and store the source with that schema in one step, as other remote sources do.

#### Scenario: A readable CSV object creates a source with a schema
- **WHEN** a caller with `gcsSource` on creates a `gcs` source for a readable CSV object with a valid key
- **THEN** the response is `201`, the source has an inferred schema from the object's header and rows, and preview,
  refresh and a pipeline run read the same rows

#### Scenario: A malformed key is refused without echo
- **WHEN** the `serviceAccountKey` is not valid JSON, or names a foreign `token_uri`
- **THEN** the response is `400`, nothing is stored, and the message contains no fragment of the key

#### Scenario: A bad bucket name is refused before any request
- **WHEN** the bucket is `My_Bucket!` or the object key is empty
- **THEN** the response is `400` and no request leaves the server

### Requirement: Read-only object reads
The connector SHALL issue only object metadata, object media and, for a source with `objectMatch`, object list GET requests
to Google's storage endpoint, through the server's egress guard. A single-object source SHALL make no list request. The
connector SHALL NOT create, overwrite, compose, delete or change the ACL of any object or bucket.

#### Scenario: Only GETs leave the server
- **WHEN** a single-object source is created, previewed, refreshed and run against a mocked storage endpoint
- **THEN** every recorded request is a GET for that bucket's object metadata or media

#### Scenario: A prefix source lists its bucket
- **WHEN** a source with `objectMatch: prefix` is read
- **THEN** the recorded requests are list GETs of that bucket with that prefix, then media GETs of the listed generations

### Requirement: Size is capped before and while reading
The connector SHALL know an object's size before reading its content, from the object's metadata or, for a source with
`objectMatch`, from the listing (where a zero-byte object is skipped), and SHALL refuse an object over the parse layer's
byte cap unread. The content read SHALL be bounded at that cap while streaming (a body that turns out
larger is abandoned, never buffered whole), SHALL read the same generation the size check saw, and SHALL run under
the shared large-read permit and the shared rows pool like other source reads. A refusal for size or row limits SHALL
be a read-limit error (`422`, or `fetchError` on create), naming the source in a run.

#### Scenario: An oversized object is refused unread
- **WHEN** the metadata reports a size over the cap
- **THEN** the read is refused as a read limit and no media request is made

#### Scenario: A body longer than its metadata says
- **WHEN** the media response streams more bytes than the cap
- **THEN** the read stops at the cap and is refused as a read limit
