## MODIFIED Requirements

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
