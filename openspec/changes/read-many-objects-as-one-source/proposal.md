## Why

A Cloud Storage or S3 source reads exactly one object. Exports usually land as many files of one shape (one per day, one
per shard), so today a user needs one source per file and a pipeline `union` step per file.

## What Changes

- `gcs` and `s3` source configs gain one optional field, `objectMatch` (`prefix` or `glob`). Absent means today's one
  object; every stored config decodes, reads and re-encodes byte for byte as before.
- With it, a read lists the bucket (a new, bounded client operation), takes the matching objects in key order, reads and
  parses each pinned to its listed version, and returns one row set.
- Columns become the union of the objects' columns, a missing one null. A column that is, say, a number in one object and
  text in another is a curated error. So is an empty match, a refused listing, or an object that changed mid-read.
- One read covers at most 200 objects, 64 MiB and the first 10,000 listed names. Objects left out are reported by the
  creation advisory and by the run's truncation notice (`objectsRead` on `truncatedReads`).
- The GCS and S3 forms gain a "Files to read" choice and say which extra permission listing needs.
- Schemas, the API contract skill, the connectors README and the MCP client types follow.

## Capabilities

### New Capabilities
- `multi-object-storage-read`: reading every object under a prefix, or matching a glob, as one source.

### Modified Capabilities
- `gcs-source-connector`: the read may also list the bucket's objects when the source asks for a prefix or glob.
- `s3-source-connector`: the same, replacing "SHALL NOT list a bucket".
- `pipeline-run-truncation-reporting`: a read that left matching objects out is reported as truncated.
- `connector-spi`: `FetchOutcome.truncated` also covers objects left out.
- `object-storage-format-parse`: a multi-object source may prefix an object's position to its parse error.
- `pipeline-source-sample-store`: a truncated sample's label counts the rows it holds, not always 1,000.

## Non-goals

Newest-object mode (HEL-587), incremental reads, config edit of `gcs`/`s3` sources, new flags, a migration.

## Impact

`domain/connectors` (object storage), `domain/engine` (limits, truncation stats), run truncation wire shape, two source
forms, `schemas/`, `helio-mcp` types (not deployed). No new dependency. Both flags stay off for every tier.
