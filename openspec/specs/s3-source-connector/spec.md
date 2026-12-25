# s3-source-connector Specification

## Purpose
An `s3` data source reads one object, every object under a prefix or matching a glob (`multi-object-storage-read`), or only the newest of those (`object-storage-refresh-mode`),
from a user's own Amazon S3 or S3-compatible bucket with the access key and secret the user supplied, turns it into rows through the object-format parse layer, and is off unless `s3Source` is on.

## Requirements

### Requirement: An s3 source names one object, its region and the user's own keys
An `s3` source SHALL be created through `POST /api/sources` with `type: "s3"` and a config of `bucket`, `objectKey`,
`region`, an optional `objectMatch` (`prefix` or `glob`; then `objectKey` is a prefix or pattern and the source reads every
matching object, see `multi-object-storage-read`), an optional `refreshMode` (`same` or `newest`; `newest` needs `objectMatch` and reads only the newest matching object, see
`object-storage-refresh-mode`), an optional `endpoint`, an optional `format` (`csv`, `json`, `ndjson`,
`parquet`; else the key's extension decides), an optional `rowCap`, `accessKeyId` and `secretAccessKey`. The bucket SHALL be
3 to 63 characters of lowercase letters, digits, `.` and `-`, starting and ending with a letter or digit, with no `..` and
not shaped like an IPv4 address; the object key SHALL be non-empty, at most 1,024 UTF-8 bytes, and, without `objectMatch`,
have no `.` or `..` path segment; the region SHALL be 1 to 32 characters of lowercase letters, digits and `-` (R2's `auto`
included). `endpoint`, when given, SHALL be an `https` URL with a host and nothing else (no user info, path other than `/`,
query or fragment), and SHALL be stored with its host lowercased and a default `:443` dropped, so the signed host is the
host sent. `accessKeyId` SHALL be 3 to 128 printable ASCII characters with no whitespace, `/`, `,` or `=` (AWS,
R2 and MinIO keys such as `minioadmin` all fit), and `secretAccessKey` 1 to 256 printable non-space ASCII characters. Any
invalid field SHALL be refused with `400` and a message that quotes none of the input, before anything is stored and
before any request. Creating the source SHALL read the object (or the matching objects, or the newest of them), infer its schema and store the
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

### Requirement: Only the user's own keys are ever used
Every read of an `s3` source (create, infer, test, preview, refresh, run) SHALL sign its requests only with the keys
stored for that source, decrypted for the source owner. The server SHALL NOT read AWS credentials from environment
variables, shared credential or config files, the instance or container metadata endpoints, web identity tokens, any
default credential chain, or the uploads backend, and no path SHALL fall back to any of them when the stored keys are
missing, undecryptable or malformed.

#### Scenario: Ambient credentials present, no usable user keys
- **WHEN** ambient AWS credentials are available to the process (environment variables, a shared credentials file and
  a metadata endpoint) and an `s3` source's stored keys are missing, undecryptable or malformed
- **THEN** the read is refused with a curated message and no request is made, with ambient credentials or otherwise

#### Scenario: A valid stored key signs the request
- **WHEN** ambient AWS credentials are present and the source's stored keys are valid
- **THEN** every recorded request is signed with the stored access key id, never the ambient one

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

### Requirement: Failures use the fetch-error envelope
A missing object (`404`), a forbidden read or rejected signature (`401`/`403`), a redirect (`3xx`, never followed), a
blocked or unreachable endpoint, a timeout, or a parse failure SHALL produce a curated message in the fetch-error
envelope (create) or a `4xx` with a curated message (infer, test, preview, refresh), never a `500`, and never a key
fragment, signature or raw upstream body. Every `s3` read SHALL end within one total deadline shorter than the
server's general request timeout (20 s).

#### Scenario: Forbidden object
- **WHEN** the stubbed endpoint answers `403` for the `HEAD`
- **THEN** create returns the source with a `fetchError` naming a permission problem, with no key or signature text

#### Scenario: Slow endpoint on create
- **WHEN** the stubbed endpoint does not answer before the read deadline during create
- **THEN** create answers within the request timeout with a `fetchError` naming a timeout, not a `503`

### Requirement: The keys are stored encrypted and never returned
The access key id and secret SHALL be stored together in one encrypted connector-credential row per source,
owner-only, written in the same transaction as the source and deleted in the same transaction as the source (delete
and workspace teardown). Every response that carries an `s3` source's config (REST source routes, list routes, and
MCP data-source tools) SHALL omit both and carry only `hasAccessKey: true`.

#### Scenario: The keys never come back
- **WHEN** an `s3` source is created, fetched, listed, and read through the MCP data-source tools
- **THEN** no response contains the access key id or the secret access key

#### Scenario: Deleting the source deletes its keys
- **WHEN** the source is deleted
- **THEN** its credential row is gone in the same transaction

### Requirement: The s3Source flag gates every entry point
An `s3Source` feature flag SHALL exist, off for every tier by default. While it is off for a caller: the `s3` brand
SHALL be absent from that caller's brand list and tile picker; create, infer and test SHALL answer `403` with code
`FEATURE_OFF` before any key is parsed or stored; config edit SHALL answer `403 FEATURE_OFF`. While it is off for a
source's owner, every read of that source (preview, refresh, run, including scheduled runs) SHALL be refused with a
curated message before any key is decrypted or request made, and the source and its data SHALL be kept. Rename and
delete SHALL stay allowed. The flag SHALL resolve off for every tier, with one warning naming the missing setting
names (never values), while `CONNECTOR_MASTER_KEY` or `CONNECTOR_MASTER_KEY_ID` is unset.

#### Scenario: Flag off refuses create
- **WHEN** a caller whose tier has `s3Source` off posts an `s3` source
- **THEN** the response is `403 FEATURE_OFF` and nothing is stored

#### Scenario: Flag off refuses a run of an existing source
- **WHEN** a pipeline reads an `s3` source whose owner's tier has `s3Source` off
- **THEN** the run reports the curated "turned off" message and no outbound request is made

#### Scenario: Flag on without secret storage is off
- **WHEN** `s3Source` is turned on for a tier but `CONNECTOR_MASTER_KEY` is unset
- **THEN** the flag resolves off for every tier and the startup log names the missing setting
