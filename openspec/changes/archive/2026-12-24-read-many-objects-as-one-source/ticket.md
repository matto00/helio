# HEL-583: Glob / prefix multi-file read → single source (union)

## Description

GCS and S3 sources accept a prefix or a glob, list the matching objects, parse each through the format layer, and union
the rows into one source. The schema is inferred over the union. Differing columns are reconciled (union of columns,
missing becomes null) and incompatible types give a curated error. The fan-out is bounded (object count, total bytes)
with an explicit truncation signal.

Parent epic HEL-426, project v0.10 Connectors, Medium. The original body predates the pipelines remodel: "DataType"
there means the source's rows and `data_sources.inferred_schema`.

## Acceptance criteria

- A prefix/glob matching N like-shaped objects gives one source whose rows are the union in a deterministic order (for
  example sorted by key).
- Differing columns reconcile to the column union (missing → null); an incompatible object gives a curated
  `fetchError`, not a partial result or a 500.
- Fan-out is bounded and truncation is explicit.
- An empty match set gives a curated error, not an empty silent success.
- Unit tests for union, column reconciliation, and bound/truncation.
- A single-object config works exactly as before.

## Out of scope

- Single-object read and auth (HEL-564, HEL-568, shipped).
- Newest-object refresh mode (HEL-587, next). Leave a clean seam, build none of it.

## Premise notes (checked 2026-12-24 against 1d03d8b9f)

- The body says prefix/glob is "already stubbed" in the configs. It is not: both configs hold one `objectKey`.
- No list operation exists in `ObjectStoreClient`; the S3 spec even forbids listing, so that requirement changes here.
