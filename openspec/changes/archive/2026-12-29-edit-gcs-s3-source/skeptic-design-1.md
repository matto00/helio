## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at b77e9a699bcdd045ebde7594eebf11f323c90427 with the change folder uncommitted. Nothing was run except `openspec validate`; everything else is reading.

### What I verified (with evidence)
- `prior-reports.sh`: `READY count=0`. `openspec validate edit-gcs-s3-source --strict`: valid. A diff of the MODIFIED requirements against the current specs shows no dropped scenario or clause.
- **Premise is true.** `SourceConfigEditService.scala:68-78` checks the flag and then always answers 400 for `gcs` and `s3`; `SourceDetailPanel.tsx` offers "Edit settings" only for `rest_api` and `sql`; `updateDataSource.ts` is a strict schema without the object keys.
- **D1, row cap is shaping.** `ObjectStorageDriverCore.inferSchema`, `preview` and `fetchInUnit` all read up to `plan.rowCap`, so a cap edit without a re-read would leave the schema out of step with the run.
- **D2, per-kind fixed set.** `keyError` tests the shared `CreateOnly` set before `editable`. `endpoint` is REST-editable and S3-fixed, so one shared set can't serve both. The design says this.
- **D3, the key stays with its bucket.** GCS `encode` escapes everything outside the RFC 3986 unreserved set, so an object key is one path segment. S3 `validKey` refuses `.` and `..` segments for one object, and a prefix goes in a query parameter. S3 requests are signed and sent on the raw path. The plan still demands recorded-request tests.
- **D4, D5, D6 are buildable.** `validateGcsCreate` and `validateS3Create` split cleanly into config rules and key rules. `envelope` already takes `previous`, and only `build` doesn't pass it. `DataSourceRepository.update` already encodes both kinds. `SourceService` holds both drivers.
- **Other write paths.** Patch-set source updates carry only a name (`PatchSetProtocol.scala:142`, `PatchSetPreviewSourceProjection`). Task 5.2 asks for the proof.
- **D9.** `useSourcePreview` keys its state by source id only, and `sourceSamplesSlice` captures once, so both would show rows from before an edit. The gap is real.
- **D11.** The four BigQuery and Snowflake texts exist as named. `isLimitError` matches BigQuery by prefix and Snowflake by exact constant, so rewording is safe. `SourceReadLimits.scala` is 398 lines, so the 400 limit is tight but workable.
- **D12.** The contract skill's `gcs` and `s3` lines ("A config edit ... is a 400") and the connectors README ("those configs cannot be edited ... needs the same rule") are the texts that would become false.
- **Ticket lines.** Row cap in app, API and MCP: D1, D8, tasks 2.2, 3.2, 4.x. Which settings and why: D1, D2. Credential rule: D2, D3, 5.2. Schema, preview, pipelines: D6, D9, D10, 5.3, 5.4. Messages: D11, 2.4, 2.5. Each has a task and a way to tell it is done. The ticket comment's readings were taken as settled.
- The test plan follows the CONTRIBUTING.md test rules: existing stubs, jest and service specs, no new browser test.

### Stated selection criterion
"**D1. Editable: `rowCap`, `objectKey`, `objectMatch`, `refreshMode`, `format`. All data-shaping.** None of them changes the host or bucket the key is sent to."
and, for the approach: "one edit path for four source kinds; one set of rules for both object kinds; no reach for the stored key beyond the bucket it is used on."

### Verdict: CONFIRM

### Non-blocking notes
1. **D9 and task 4.3: a sample request in flight.** Deleting the kept entry isn't enough. If `fetchSourceSample` was sent before the edit and settles after the removal, its `fulfilled` case writes the old rows back as `ready`, and capture-once then keeps them for the session. The only guard is the sign-out `epoch`. That would break the new requirement "SHALL not reuse the sample ... it kept from before". Object reads can take 15 s, so it is reachable. Drop an answer whose entry was removed (for example, match the request id or a per-source generation) and add one slice test. Task 4.3's "an answer in flight" should cover the page's preview and this one.
2. **D12 misses `helio-mcp/README.md:283`** ("edit a REST/SQL source's settings in place"). `CREATE_ONLY_NOTE`, the header comment and the "tuning-only edit never reads the source" sentence in `updateDataSource.ts` also need the object-source exception, because `rowCap` re-reads there.
3. **`previous` on `build`** should stay an optional last parameter, so the create callers don't change.
4. **Touched keys (D8).** Choosing "One file" after touching "newest" must send `refreshMode: null` or nothing, never `"newest"`. Give that sequence a unit case as well as the stored-mode one.
5. **The fallback 400** at `SourceConfigEditService.scala:118` ("config can only be edited on rest_api and sql sources") becomes false. Reword it with 2.2.
6. **Task 5.2:** include a key that is exactly `..`. On GCS that is the one shape Pekko's dot-segment collapse can act on. By reading it stays on the stored bucket, but the test should show it.
