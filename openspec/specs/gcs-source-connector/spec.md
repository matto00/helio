# gcs-source-connector Specification

## Purpose
A `gcs` data source reads one object, every object under a prefix or matching a glob (`multi-object-storage-read`), or only the newest of those (`object-storage-refresh-mode`),
from a user's own Google Cloud Storage bucket with the service-account key the user supplied, turns it into rows through the object-format parse layer, and is off unless the `gcsSource` flag is on.

## Requirements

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

### Requirement: Only the user's own key is ever used
Every read of a `gcs` source (create, infer, test, preview, refresh, run) SHALL authenticate only with the key stored
for that source, decrypted for the source owner. The server SHALL NOT use Application Default Credentials, any
default credential chain, metadata-server credentials, or the uploads backend's credentials for a `gcs` read, and no
path SHALL fall back to them when the stored key is missing, undecryptable or malformed. The token scope SHALL be
read-only for storage. The token endpoint SHALL be Google's fixed token endpoint, never one named inside the key.

#### Scenario: Ambient credentials present, no usable user key
- **WHEN** ambient Google credentials are available to the process and a `gcs` source's stored key is missing or
  cannot be decrypted
- **THEN** the read is refused with a curated message and no request is made with the ambient credentials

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

### Requirement: Failures use the fetch-error envelope
A missing object (`404`), a forbidden read (`401`/`403`), a token exchange failure, a timeout, or a parse failure SHALL
produce a curated message in the fetch-error envelope (create) or a `4xx` with a curated message (infer, test,
preview, refresh), never a `500`, and never a key fragment, access token, or raw upstream body. Every `gcs` read
SHALL end within one total deadline shorter than the server's general request timeout (20 s), so a slow create still
answers with the envelope rather than the server's own timeout response.

#### Scenario: Slow storage endpoint on create
- **WHEN** the mocked storage endpoint does not answer before the read deadline during create
- **THEN** create answers within the request timeout with the source's `fetchError` naming a timeout, not a `503`

#### Scenario: Forbidden bucket
- **WHEN** the storage endpoint answers `403` for the object's metadata
- **THEN** create returns the source with a `fetchError` naming a permission problem, with no token or key text

### Requirement: The key is stored encrypted and never returned
The key SHALL be stored whole in one encrypted connector-credential row per source, owner-only, written in the same
transaction as the source and deleted in the same transaction as the source (delete and workspace teardown). Every
response that carries a `gcs` source's config (REST source routes, list routes, and MCP data-source tools) SHALL omit
the key and carry only the key's client email and `hasServiceAccountKey: true`.

#### Scenario: The key never comes back
- **WHEN** a `gcs` source is created, fetched, listed, and read through the MCP data-source tools
- **THEN** no response contains the private key, the key id, or the key JSON

#### Scenario: Deleting the source deletes its key
- **WHEN** the source is deleted
- **THEN** its credential row is gone in the same transaction

### Requirement: The gcsSource flag gates every entry point
A `gcsSource` feature flag SHALL exist, off for every tier by default. While it is off for a caller: the `gcs` brand
SHALL be absent from that caller's brand list and tile picker; create, infer and test SHALL answer `403` with code
`FEATURE_OFF` before any key is parsed or stored; config edit SHALL answer `403 FEATURE_OFF`. While it is off for a
source's owner, every read of that source (preview, refresh, run, including scheduled runs) SHALL be refused with a
curated message before any token or storage request, and the source and its data SHALL be kept. Rename and delete
SHALL stay allowed. Because the key cannot be stored without connector-secret encryption, the flag SHALL resolve off
for every tier, with one warning naming the missing setting names (never values), while `CONNECTOR_MASTER_KEY` or
`CONNECTOR_MASTER_KEY_ID` is unset, even if configured or overridden on.

#### Scenario: Flag on without secret storage is off
- **WHEN** `gcsSource` is turned on for a tier but `CONNECTOR_MASTER_KEY` is unset
- **THEN** the flag resolves off for every tier and the startup log names the missing setting

#### Scenario: Flag off refuses create
- **WHEN** a caller whose tier has `gcsSource` off posts a `gcs` source
- **THEN** the response is `403 FEATURE_OFF` and nothing is stored

#### Scenario: Flag off refuses a run of an existing source
- **WHEN** a pipeline reads a `gcs` source whose owner's tier has `gcsSource` off
- **THEN** the run reports the curated "turned off" message and no outbound request is made

### Requirement: The uploads storage backend is unchanged
The uploads GCS backend (`HELIO_UPLOADS_BACKEND=gcs`) SHALL behave exactly as before and SHALL share no client,
credential or configuration with `gcs` sources.

#### Scenario: Uploads backend specs pass unchanged
- **WHEN** the uploads file-system specs run after this change
- **THEN** they pass with no edits to them or to the uploads backend's code
