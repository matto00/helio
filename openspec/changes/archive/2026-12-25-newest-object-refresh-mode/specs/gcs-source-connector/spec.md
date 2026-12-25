## MODIFIED Requirements

### Requirement: A gcs source names one object and the user's own key
A `gcs` source SHALL be created through `POST /api/sources` with `type: "gcs"` and a config of `bucket`, `objectKey`,
an optional `objectMatch` (`prefix` or `glob`; then `objectKey` is a prefix or pattern and the source reads every matching
object, see `multi-object-storage-read`), an optional `refreshMode` (`same` or `newest`; `newest` needs `objectMatch` and reads only the newest matching object, see
`object-storage-refresh-mode`), an optional `format` (`csv`, `json`, `ndjson`, `parquet`; else the key's extension
decides), an optional `rowCap`, and `serviceAccountKey` (the full Google service-account JSON key). The bucket SHALL follow
GCS bucket naming (lowercase letters, digits, `-`, `_`, `.`; starts and ends with a letter or digit; 3 to 63 characters, or
up to 222 for a dotted name whose dot-separated parts are each at most 63); the object key SHALL
be non-empty and at most 1,024 UTF-8 bytes. A key that is not a standard Google service-account key (wrong type,
missing email or private key, or a token endpoint or universe domain other than Google's) SHALL be refused with `400`
and a message that quotes none of the input. Creating the source SHALL read the object (or the matching objects, or the newest of them), infer its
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
