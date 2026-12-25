## Context

`ObjectStorageDriverCore` (shared by both drivers) runs gate → credential → stat → permit → read → parse under one 15 s
deadline, over `ObjectStoreClient.open(loc)` / `ObjectStoreSession`. Both read paths (SPI and `fetchInUnit`) already go
through that core, so the union lives there once. The large-read permit is one per instance. A single read holds at most
one object's bytes (15 MiB cap), one parsed object (300,000 cells, 750,000 JSON values) and the kept rows (rows pool).

## Goals / Non-Goals

**Goals:** one source over N objects, same rows on every path, bounded memory and time, nothing left out silently.
**Non-Goals:** newest-object mode (HEL-587), config edit, incremental reads, listing without a user's own key.

## Decisions

**D1 Config.** New optional `objectMatch: "prefix" | "glob"` on `GcsSourceConfig`/`S3SourceConfig`, payloads, codecs and
schemas. `objectKey` stays required and holds the prefix or pattern. Absent = the exact object, even if the key contains
`*`, and is not written by the codec, so old configs round-trip byte for byte. An unknown value is a `400` on write; on
decode it makes every read fail validation (never "treat as one object"). No migration (`config` is JSON).
Rejected: wildcards inferred from `objectKey` (breaks real keys that contain `*`).

**D2 Match language** (`ObjectGlob`, matched against the whole object key by code point). `*` = any run without `/`, `?` =
one character but `/`, `**` = any run including `/`; everything else is literal, no escape. `prefix` = every key that
starts with the text (so `exports/2026` also takes `exports/2026-01.csv`), at any depth. Non-empty, at most 1,024 UTF-8
bytes. The text before the first wildcard is the list prefix. The matcher is bit-parallel (one state bit per literal, a
self-loop bit per star, one pass over the key): cost is key length × ⌈pattern/64⌉ words, whatever the content; no regex.

**D3 Listing.** `ObjectStoreClient.openBucket(bucket)` gives an `ObjectBucketSession`: `list(prefix, pageToken)` returning
refs (`key`, `size`, `version`, `readBound`), and `stat(ref)` and `read(ref, maxBytes)`, both returning the typed failure
of D9, the read pinned to `ref.version`. One key load and one token exchange serve the whole read. `open(loc)` and its two
implementations' requests do not change.
- GCS: `GET b/{bucket}/o?prefix=&maxResults=1000&fields=nextPageToken,items(name,size,generation,contentEncoding)&pageToken=`.
- S3: `ListObjectsV2`: `list-type=2`, `max-keys=1000`, `prefix`, `continuation-token`. `AwsSigV4.canonicalQuery` encodes
  names and values (RFC 3986 unreserved kept, `/` as `%2F`) and sorts by encoded name; the same string is the wire query
  (`rawTarget`). Vectors: AWS's published "GET Bucket (List Objects)" example (`max-keys=2&prefix=J`), its `?lifecycle=`
  example and the `get-vanilla-query-order-key` suite cases, as literals. The stub's own verifier is a second check.
- S3's XML is read with a StAX reader, DTDs and external entities off; no `encoding-type`, so a key XML cannot carry is a
  curated error; text events are coalesced, since an ETag arrives as `&quot;…&quot;` (the stub sends it so). An endpoint is user-controlled: a page body is capped at 4 MiB and at 1,000 entries, sizes and tokens are
  parsed strictly, and "truncated without a token" or a repeated token is an error.
- Requests go through `GuardedObjectFetch` with the user's own key under the same flag gate and deadline.

**D4 Selection** (`ObjectSelection`, provider-neutral, the HEL-587 seam: a function from the listing to the refs to read).
Keys ending in `/` and zero-byte objects are skipped (placeholders, `_SUCCESS`). Listed keys must be strictly ascending in
UTF-8 byte order, across pages too; else a curated error. That makes "first N by key" true without holding all names, and
lets listing stop at 201 matches. Bounds: 10 pages (10,000 names), 200 objects, 64 MiB of listed sizes (whole objects,
a prefix of the ordered matches). All selected objects are checked before any content is read: format (explicit, else each
key's extension; an unknown extension is an error that suggests a pattern such as `*.csv`), size ≤ 15 MiB, S3 key shape.
Mixed known formats are allowed; D6 catches clashes. Nothing matched = curated error, which names the 10,000 bound if hit.

**D5 Reading.** Under one large-read permit taken after listing. Consecutive objects form a group while there are at most 8
and their `readBound`s sum to ≤ 15 MiB (`caps.maxBytes`): a group is fetched concurrently, so the bytes held never exceed
one single-object read. Then each is parsed in order and its bytes dropped. `readBound` is the listed size, or 15 MiB for a
GCS object with a `contentEncoding` (Google may decompress it), which therefore reads alone. Each GET is itself capped at
that object's `readBound`, so a store that sends more than it listed cannot exceed the group's sum. Every GET is pinned
(`generation` / `If-Match`); 404 or 412 = "changed or removed while the source was read".
- **The rule for the outcome:** it is exactly that of reading the objects one by one in key order and stopping at the
  object that brings `cap + 1` rows, after D4's up-front checks have passed for all selected objects. Grouping is only a speed-up: up to 7 objects behind the stop may have been requested,
  but none is parsed, none contributes rows, and a failure of one is ignored. No further group is requested after the
  stop. Before the stop, the first failure in key order fails the read, whatever finished first.
- The deadline is checked between groups and before each parse. All of a group's requests have ended before the permit
  is released.
- Memory: kept rows are charged to the rows pool as each object is parsed, and one read may hold 192 MB by that estimate
  (`ObjectReadBudgetBytes`, as SQL and BigQuery); over it is a curated limit error, not "busy".
- Time: the 15 s total stays (it must fit Pekko's 20 s). At ~150 ms a request, 200 small objects are 25 groups ≈ 4 s.
  Parquet starts one child JVM per object, so perhaps 10 to 15 small files fit; past that the timeout message says to
  match fewer objects, and so does the form hint when the format is Parquet. The permit is held at most as long as a slow single read holds it today.

**D6 Union** (`ObjectRowUnion`). Input: kept rows per object, already cut to the row cap. (1) `JsonFlattener.detectColumns`
over ALL rows: map classification, column limit, name length and the same-hash guard hold for the union. (2) rows ×
columns ≤ `caps.maxCells`, and the null-filled size is charged, before anything is built. (3) each row is flattened with
those map paths, an object leaf becomes its JSON text (what a run holds; makes a second flattening a no-op), absent columns
become null. Filling after flattening matters: a null at `a` beside `a.x` elsewhere would invent a column.
(4) Compatibility: per object and column, today's inference type; across objects two types are compatible when
`widenJson` joins them without its catch-all (equal, integer/float, timestamp/string). Anything else (number vs text,
boolean vs text, number vs boolean) is an error. `widenJson` is refactored onto one `join: Option` so there is one table.
Nulls have no type. A mix inside ONE object stays text, as today. CSV is always text, so CSV against CSV never clashes.
The error gives the object's position in key order and its column's position, never a name.

**D7 Same rows on every path.** The core gets one `readUnion(plan, cap)`; run and sample use the source's cap. Infer, create
and refresh read the same `cap` rows (not 100, which would usually see only the first object), so the stored schema is the
run's. Preview reads the same union and shows its first 10. Test lists until the first match, checks its format and size
and stats it (proves list and read permission). `ObjectReadPlan` gets the mode; the `exact` branch is today's code.

**D8 Truncation.** Two exclusive signals. Row cap: `truncated`, as today. Objects left out (count, bytes or list bound):
`FetchOutcome.truncated = true` with `objectsRead = Some(n)`; when the row cap also cut, the row-cap clause is used.
`objectsRead` is threaded beside `pagesFetched` (stats, `TruncatedRead`, response, persisted JSON, record schema, MCP
types), optional and absent from old rows. The one clause, true for every bound, is exactly: `Source "X" truncated: this run
read the first 200 matching objects in name order (1,234 rows), because one read covers at most 200 objects, 64 MiB and 10
pages of names, so other matching objects may have been left out (the total number of rows is not known).` followed by the
shared consequence sentence; numbers are printed as the row-cap clause prints them.
Create: `InferredSchema.readNotice` fills `rowCapNotice` for either signal; `/infer` returns it as an optional
`readNotice`. The composer moves to `PipelineTruncationNotice` (`PipelineRunService` is at 400 lines).

**D9 Errors.** New texts live in `MultiObjectMessages`, input-free, each registered with `isLimitError`, so a run shows
them instead of "Pipeline execution failed" (`422`; `fetchError` on create). An object's own parse error is prefixed
`Object n (in name order): `, stripped like `Page n: ` for classification; busy stays busy. Refused listing names the
permission: `storage.objects.list` / `s3:ListBucket`. The clients' list and pinned-read calls return the typed failure
(refused, not found, other), and `ObjectUnionRead`/`ObjectSelection` map it: list 404 = no such bucket, read 403 = the key
may not read a matched object, read 404/412 = changed. The same-hash refusal of a union uses `HeaderSameHashMessage`
("rename some columns"), not the root-selector advice. Single-object texts and classification do not change.

**D10 Frontend.** A shared `ObjectPathFields` in both forms: a "Files to read" `Select` (One file / All files under a prefix /
Files matching a pattern) above the path field, whose label, hint and placeholder follow it. For the last two the hint
adds the list permission. The source list and detail show the path plus "(all files under this prefix)" / "(pattern)".
The surfaces driven only by the truncated boolean become cause-neutral, with no new wire field, because the notice beside
them names the cause: `TruncatedRowCountBadge` "Partial: this run read only part of its source data", `SpineRunStatus`
" · Partial (source not fully read)", `SpineStepRow` ", partial (source not fully read)". `describeSampleLabel` takes the
head from the rows actually returned: "first 200 of 200+ rows", unchanged ("first 1,000 of 1,000+") for a full sample. This
also corrects a REST or SQL source whose `rowCap` is under 1,000 ("first 500 of 3,303 rows", today a false "first 1,000").
`docs/live-draft-preview.md` describes that label and follows.

## Risks / Trade-offs

- A type clash past the row cap is not seen, because those rows are not read by a run either.
- S3 directory buckets list out of order; D4 refuses them with a clear text rather than guessing.
- Refresh has no field for the notice; the next run reports it.
- HEL-2239 rewrites source-row reads: nothing here reads a source's stored column list. Merge main when it lands.

## Planner Notes

Self-approved: `objectMatch` as the field name; skipping zero-byte objects; error (not skip) on an unknown extension;
the limits 200 / 64 MiB / 10,000 / 8; infer over the run's rows. No new dependency, no migration, no new flag.
