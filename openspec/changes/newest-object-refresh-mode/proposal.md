## Why

Exports often land as one dated file a day, and each new file replaces the last. Today a Cloud Storage or S3 source can
read one fixed file, or every matching file together. Neither gives "always the latest export".

## What Changes

- `gcs` and `s3` source configs gain one optional field, `refreshMode`: `same` (the default, today's behaviour) or
  `newest`, which needs `objectMatch` and reads only the newest object under the prefix or matching the pattern.
- Newest = the latest time the object's content was written to the bucket; if two share that time, the later name wins.
  Every path (connection test, infer, create, refresh, preview, sample, run) picks by this rule.
- If the bucket lists more names than one read covers, the read fails and says to narrow the prefix. It never reads an
  older file in place of one it could not see.
- A preview says which file it read (`newestObject`), and the source detail panel gains Preview for these two kinds.
- The forms gain an "Of these, read" choice for a prefix or pattern. The docs state the rule, the list permission and the
  boundary with incremental sync: every read replaces, nothing is appended.

## Capabilities

### New Capabilities
- `object-storage-refresh-mode`: what a refresh or run of a `gcs` or `s3` source reads again: the same objects, or the
  newest one.

### Modified Capabilities
- `multi-object-storage-read`: its union rules apply unless `refreshMode` is `newest`; the connection test follows the mode.
- `gcs-source-connector`, `s3-source-connector`: the config takes `refreshMode`.
- `object-storage-format-parse`: a parse error may be prefixed with "the newest object", as it may with a position.
- `connector-spi`, `pipeline-run-truncation-reporting`: "objects left out" is never reported for a `newest` source.

## Impact

Backend: `ObjectSelection`, the two listing sessions, `ObjectStorageDriverCore`, both configs, payloads and codecs, the
preview response. Frontend: `ObjectPathFields`, both forms, the source detail panel and location text. No migration, no
new flag or dependency; both source flags stay off. A config edit stays refused for these kinds, so the mode is chosen at
creation.
