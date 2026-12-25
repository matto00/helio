## MODIFIED Requirements

### Requirement: An s3 source names one object, its region and the user's own keys
An `s3` source SHALL be created through `POST /api/sources` with `type: "s3"` and a config of `bucket`, `objectKey`,
`region`, an optional `objectMatch` (`prefix` or `glob`; then `objectKey` is a prefix or pattern and the source reads every
matching object, see `multi-object-storage-read`), an optional `endpoint`, an optional `format` (`csv`, `json`, `ndjson`,
`parquet`; else the key's extension decides), an optional `rowCap`, `accessKeyId` and `secretAccessKey`. The bucket SHALL be
3 to 63 characters of lowercase letters, digits, `.` and `-`, starting and ending with a letter or digit, with no `..` and
not shaped like an IPv4 address; the object key SHALL be non-empty, at most 1,024 UTF-8 bytes, and, without `objectMatch`,
have no `.` or `..` path segment; the region SHALL be 1 to 32 characters of lowercase letters, digits and `-` (R2's `auto`
included). `endpoint`, when given, SHALL be an `https` URL with a host and nothing else (no user info, path other than `/`,
query or fragment), and SHALL be stored with its host lowercased and a default `:443` dropped, so the signed host is the
host sent. `accessKeyId` SHALL be 3 to 128 printable ASCII characters with no whitespace, `/`, `,` or `=` (AWS,
R2 and MinIO keys such as `minioadmin` all fit), and `secretAccessKey` 1 to 256 printable non-space ASCII characters. Any
invalid field SHALL be refused with `400` and a message that quotes none of the input, before anything is stored and
before any request. Creating the source SHALL read the object (or the matching objects), infer its schema and store the
source with that schema in one step, as other remote sources do.

#### Scenario: A readable CSV object creates a source with a schema
- **WHEN** a caller with `s3Source` on creates an `s3` source for a readable CSV object with valid keys
- **THEN** the response is `201`, the source has an inferred schema from the object's header and rows, and preview,
  refresh and a pipeline run read the same rows

#### Scenario: Missing keys are refused, not read with ambient credentials
- **WHEN** `accessKeyId` or `secretAccessKey` is absent or blank on create, infer or test
- **THEN** the response is `400`, nothing is stored, and no request leaves the server

#### Scenario: An invalid endpoint is refused before any request
- **WHEN** the endpoint is `http://minio.local:9000`, or carries a path, query or user info
- **THEN** the response is `400`, the message quotes none of the input, and no request leaves the server

### Requirement: Read-only object reads
A single-object source SHALL issue only an object `HEAD` and an object `GET` per read. A source with `objectMatch` SHALL
issue only bucket list requests (`ListObjectsV2`) and object `GET`s (and one object `HEAD` for a connection test). Every
request SHALL be signed with AWS Signature Version 4 for the source's region and the `s3` service, its query string
included, and go through the server's egress guard to the AWS regional endpoint (or the configured endpoint, path-style).
The connector SHALL NOT put, copy, delete, tag or change the ACL of any object or bucket.

#### Scenario: Only HEAD and GET leave the server
- **WHEN** a single-object source is created, previewed, refreshed and run against a stubbed S3 endpoint
- **THEN** every recorded request is a HEAD or GET of that bucket and object key

#### Scenario: An S3-compatible endpoint override is honoured
- **WHEN** a source has `endpoint` set to an S3-compatible store
- **THEN** its requests go to that host, path-style (`/{bucket}/{key}`), signed for the source's region

#### Scenario: A list request is signed as sent
- **WHEN** a prefix contains a space, `+`, `/`, `=`, `&` or non-ASCII characters
- **THEN** the query on the wire equals the signed canonical query and a signature-checking endpoint accepts it

### Requirement: Size is capped before and while reading
The connector SHALL know an object's size and ETag before reading its content and refuse an object over the parse layer's
byte cap unread. A single-object source SHALL take both from the `HEAD` response, where a missing, zero or malformed size,
or a missing ETag, SHALL be a refusal, never "read anyway" (a missing size cannot be told from a zero-byte object, and
neither holds rows). A source with `objectMatch` SHALL take both from the listing, where a missing or malformed size or a
missing ETag SHALL be a refusal and a zero-byte object SHALL be skipped. The content read SHALL be bounded at that cap while
streaming (a body that turns out larger is abandoned, never buffered whole), SHALL be conditional on the ETag the size check
saw (`If-Match`; a changed object is refused with a curated message), and SHALL run under the shared large-read permit and
rows pool like other source reads. A refusal for size or row limits SHALL be a read-limit error (`422`, or `fetchError` on
create).

#### Scenario: An oversized object is refused unread
- **WHEN** the `HEAD` reports a `Content-Length` over the cap
- **THEN** the read is refused as a read limit and no `GET` is made

#### Scenario: An absent, zero or malformed size is refused unread
- **WHEN** the `HEAD` has no `Content-Length`, `Content-Length: 0`, or a non-numeric one
- **THEN** the read is refused with the curated "size could not be read" message and no `GET` is made

#### Scenario: The request sent is the request signed
- **WHEN** the object key contains a space, `+`, `%`, `~`, `//` or non-ASCII characters
- **THEN** the request target on the wire equals the signed canonical URI and a signature-checking endpoint accepts it

#### Scenario: A body longer than its metadata says
- **WHEN** the `GET` response streams more bytes than the cap
- **THEN** the read stops at the cap and is refused as a read limit

#### Scenario: A host that accepts and never answers does not hold the read budget
- **WHEN** the endpoint accepts the connection and sends no headers, or sends headers and then trickles the body past the read deadline
- **THEN** the read ends at its deadline with a curated timeout or unreachable message, the shared large-read permit is free again, and the connection is closed

#### Scenario: The object changed between size check and read
- **WHEN** the `GET` answers `412 Precondition Failed`
- **THEN** the read is refused with a curated "the object changed while it was read" message
