## Standing Constraints

## 1. Red first (committed before the code it covers; raw runner output kept as `red-evidence/*.txt`)

- [x] 1.1 Pin today: golden stored configs (both kinds, all optional fields) and the exact single-object request lists, as guards that pass on main
- [x] 1.2 Red: driver specs over `GcsStub`/`S3Stub` for prefix and glob union, column reconciliation, clash, empty match, 201 objects, row-cap stop
- [x] 1.3 Red: `AwsSigV4` canonical-query vectors (literals from AWS's published examples, source URL in a comment)

## 2. Backend: config and matching

- [x] 2.1 `objectMatch` in both domain configs, payloads, codecs, `toDomainChecked`, validation (400 on unknown; unknown stored value fails reads)
- [x] 2.2 `ObjectGlob`: bit-parallel matcher, static prefix, prefix mode
- [x] 2.3 `AwsSigV4.canonicalQuery` and signing with a query

## 3. Backend: listing and reading

- [x] 3.1 `ObjectBucketSession` seam; GCS list (strict JSON) and S3 `ListObjectsV2` (StAX, no DTD), 4 MiB page cap, list-permission message
- [x] 3.2 `ObjectSelection`: skips, order check, page/count/byte bounds, up-front format, size and key checks
- [x] 3.3 `ObjectUnionRead`: permit, groups of at most 8 within 15 MiB, pinned reads, in-order parse, early stop, pool charge, 192 MB budget, deadline
- [x] 3.4 `ObjectRowUnion` and the one type-join table in `SchemaInferenceEngine`
- [x] 3.5 `ObjectStorageDriverCore`: union branch for test, infer, fetch and preview; `SourceGcsOps`/`SourceS3Ops` preview over the source's cap
- [x] 3.6 `MultiObjectMessages`, `isLimitError` registration, `Object n (in name order): ` prefix handling

## 4. Backend: truncation signal

- [x] 4.1 `objectsRead` through `FetchOutcome`, `SourceReadStats`, `TruncatedRead`, response, stored JSON and its parser; `PipelineTruncationNotice`
- [x] 4.2 `InferredSchema.readNotice` into `rowCapNotice` on create and `readNotice` on `/infer`

## 5. Contract and docs

- [x] 5.1 `schemas/` (both source responses, create response, infer, run record), OpenAPI if it names these shapes, helio-mcp types and tool text
- [x] 5.2 helio-api-contract skill, connectors README (listing permission, bounds, glob language, Parquet time note, HEL-587 seam)

## 6. Frontend

- [x] 6.1 `ObjectPathFields` in `GcsSourceForm` and `S3SourceForm`, types, create payloads (field absent for one file)
- [x] 6.2 Source list and detail text for a prefix or pattern source
- [x] 6.3 Cause-neutral truncation texts: `TruncatedRowCountBadge`, `SpineRunStatus`, `SpineStepRow`; `describeSampleLabel` head from the rows returned (REST/SQL caps under 1,000 change too), `docs/live-draft-preview.md`; their tests

## 7. Tests

- [x] 7.1 Glob: semantics table, code points, brute-force comparison with a reference matcher, worst-case time at 10,000 keys
- [x] 7.2 Listing: pagination, token rules, order check, hostile XML (DTD, huge page, bad sizes), special characters in prefixes on the wire
- [x] 7.3 Reading: groups and bytes in flight (a store that streams more than it listed included), an up-front refusal behind the stop, pinned versions, 404/412, gzip `readBound`, deadline between groups, permit and pool returned, a failing object behind the row-cap stop in the same group (ignored) and before it (fails)
- [x] 7.4 Union: nested columns, map paths, all-null column, type table, same-hash union, cell limit, both read paths equal, preview equal
- [x] 7.5 Exact bounds: 200/201 objects, 64 MiB edge, 10 pages, cap and cap + 1 rows
- [x] 7.6 Ambient-credential, secret-leak, flag-off and egress specs extended to the list request
- [x] 7.7 Run-level: the whole D8 clause pinned as text, notice on run, stored record, sample; old records decode; create and infer notices
- [x] 7.8 Frontend jest for both forms and labels; e2e form check at desktop and 390 px, light and dark
- [x] 7.9 Mutations with kept output: null fill, order, pin, permit release, object bound, clash check, query sort
- [x] 7.10 Heap measurement of the worst union (200 objects, 192 MB rows) against the single-object worst case, in `measurements.md`
