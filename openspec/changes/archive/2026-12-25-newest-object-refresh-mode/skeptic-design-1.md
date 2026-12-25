## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 6f3ac786c23fb7e140d53b4ec284b85da5b6619a (planning artifacts uncommitted). `prior-reports.sh`: `READY count=0`.
Read-only review of the artifacts and the code they build on; no tests or servers were run.

### What I verified (with evidence)
- Ticket copy: `ticket.md` matches the Linear text except headings, punctuation and labelled additions. Every AC maps to a task: `same` refresh 1.1; newest rule 3.1; vendor parity 3.5; no-new-object 3.5 and empty prefix 3.2; default unchanged 1.1.
- The seam is real: `ObjectSelection.matching` walks pages in key order, stops early at `want`, and stops at 10 pages with `listBoundHit`. D4 (whole listing, no early stop, `NewestNotCertain`) is the right change, and "exactly 10 pages is fine" fits the existing page-count check.
- `ObjectUnionRead.read` works for a selection of one, `leftOut = false`: `ObjectRowUnion.clash` cannot fire with one object, and `objectsRead` stays unset (`ObjectStorageDriverCore.fetchInUnit`).
- Reads stay pinned: GCS `generation=`, S3 `If-Match`; 404 and 412 become `Changed`.
- Position prefixes come from `ObjectSelection.check`, `ObjectUnionRead.parse` and `readMessage`. D6 replaces them, and `SourceReadLimits.isLimitError` strips through `withoutObjectPrefix`, so the registration plan is sufficient.
- D1 follows existing behaviour: `GcsConfigCodec.decode` already keeps a non-string `objectMatch` as an unknown value; `draftConfig` is the one funnel for create, infer and test.
- D8: `refreshGcs` infers first and calls `upsertInferredSchema` only on `Right`.
- D7: `SourceRefreshPreviewOps.preview` uses `findByIdOwned`; the panel's `else` branch answers "Preview is not supported" for gcs and s3 today. The engine maps `FetchOutcome` field by field, so a new field does not reach run records unless added.
- Config edit is refused for both kinds (`SourceConfigEditService`), as the design says.
- `openspec validate newest-object-refresh-mode --strict`: valid. It does not detect contradictions with unmodified specs (below).

### Stated selection criterion
"Time, not name: names do not sort by date in general (`export-9` against `export-10`, `12-31-2026`), and "the export that just landed" is what the user means."

### Verdict: REFUTE

The design is sound. The contract deltas are incomplete: three existing specs would contradict the shipped behaviour, one of them on a SHALL.

### Change Requests
1. **Add a delta for `object-storage-format-parse`.** `openspec/specs/object-storage-format-parse/spec.md:71-72` says a connector that reads several objects "MAY put the failing object's position in front of the message, and SHALL otherwise forward it unmodified". D6 puts `The newest object: ` in front of parse errors. That is not a position, so the design breaks this SHALL as written. Modify "Curated errors only" to allow it. HEL-583 changed this same requirement when it added the position prefix.
2. **Add deltas for `gcs-source-connector` and `s3-source-connector`.** The first requirement of each enumerates the config fields and says that with `objectMatch` "the source reads every matching object". With `refreshMode: newest` that is false, and the new field is missing from both lists. Add the optional `refreshMode` (needs `objectMatch`; see `object-storage-refresh-mode`), and correct "every matching object" and "(or the matching objects)". Check both Purpose lines too.
3. **Update `proposal.md` "Modified Capabilities"** to list these three. It names only `multi-object-storage-read`.

### Non-blocking notes
- Zero-byte objects: if today's export lands empty (a failed job), newest mode reads yesterday's file, and only the preview line shows it. D2 and the spec decide this explicitly and it matches the union, but it sits close to "never an older file read silently". Add it to task 5.2's list of README cases, which omits it.
- D6's "`RefreshModeInvalid`-type config texts live with `ObjectRefreshMode`" is garbled. Say plainly which texts are read-limit messages and which are config-validation messages (as `ObjectMatch.InvalidMessage` is today).
- Enabling Preview also exposes it for single-object sources. That path returns raw rows (`readRows`), while a run flattens them (`flattenedRows`), so nested JSON shows as JSON text under one column (`formatCell`), not the dotted columns of the schema above it. Look at one such preview in task 4.3.
- `SourceDetailPage` renders `SourceDetailPanel` without a `key`, and the panel has no effect that clears `previewRows` on a source change. Task 4.2 clears the "Read <key>" line; clear the rows with it, or the two can disagree.
- `helio-mcp`'s `RowsPreview` passes the preview body through, so an owner's MCP client will also receive `newestObject`. Consider adding the optional field to that type.
- `SourceReadLimits.scala` (397 lines) and `SourceDetailPanel.tsx` (388) are near the 400 limit; [C4] applies.
