## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 6f3ac786c23fb7e140d53b4ec284b85da5b6619a (planning artifacts uncommitted). `prior-reports.sh`: `READY count=1`.
Read-only review of the artifacts, the main specs and the code; no tests or servers were run.

### What I verified (with evidence)
- Deltas compared word by word with the main specs: all five MODIFIED requirement names exist, and only the intended words differ. No existing text or scenario is lost. `openspec validate newest-object-refresh-mode --strict`: valid.
- D4 against `ObjectSelection.matching`: today it stops at `want` matches and sets `listBoundHit` when page 10 names an eleventh. One shared walk with no early stop and `NewestNotCertain` in place of `listBoundHit` is implementable, and "exactly 10 pages is fine" holds.
- D3 against `GcsBucketSession.ListFields`/`ref` and `S3ListingXml.entry`: neither reads a time today; both are strict per-field parsers with room for an optional one.
- D5 against `ObjectUnionRead.read` and `ObjectStorageDriverCore`: test, infer, fetch and preview all pass through `ObjectSelection.first` or `select`; one selected object with `leftOut = false` leaves `objectsRead` unset.
- D6 against `MultiObjectMessages`: the config texts and the read-limit texts are now separated clearly. `withoutObjectPrefix` is the one place `SourceReadLimits` strips the prefix.
- D7 against `SourceRefreshPreviewOps.preview`: `findByIdOwned`, so only the owner gets the key.
- D8: `refresh` updates by `source.id` through `upsertInferredSchema`, only on `Right`.
- Every ticket AC maps to a task: `same` refresh and failure 1.1; newest rule 3.1 and 3.3; vendor parity 3.5; no-new-object 3.5; empty prefix 3.2; default unchanged 1.1. The driver's additions map to 3.2, 3.5 and 4.2.
- Searched `openspec/specs` for every statement about `objectMatch` and matching objects. This found the contradictions in change request 1.

### Stated selection criterion
"Time, not name: names do not sort by date in general (`export-9` against `export-10`, `12-31-2026`), and "the export that just landed" is what the user means."

### Prior change requests
- skeptic-design-1.md #1: "**Add a delta for `object-storage-format-parse`.** `openspec/specs/object-storage-format-parse/spec.md:71-72` says a connector that reads several objects "MAY put the failing object's position in front of the message, and SHALL otherwise forward it unmodified". D6 puts `The newest object: ` in front of parse errors. That is not a position, so the design breaks this SHALL as written. Modify "Curated errors only" to allow it. HEL-583 changed this same requirement when it added the position prefix." — RESOLVED (`specs/object-storage-format-parse/spec.md`: "or the newest of several, MAY put the failing object's position, or that it is the newest object, in front")
- skeptic-design-1.md #2, "**Add deltas for `gcs-source-connector` and `s3-source-connector`.** The first requirement of each enumerates the config fields and says that with `objectMatch` "the source reads every matching object". With `refreshMode: newest` that is false, and the new field is missing from both lists. Add the optional `refreshMode` (needs `objectMatch`; see `object-storage-refresh-mode`), and correct "every matching object" and "(or the matching objects)"." — RESOLVED (both delta files add the field and "or the newest of them"; "every matching object" is qualified by the `refreshMode` clause that follows it)
- skeptic-design-1.md #2, second part: "Check both Purpose lines too." — UNRESOLVED. No artifact mentions them. Both still say "reads one object, or every object under a prefix or matching a glob", which leaves out the newest mode. A MODIFIED delta cannot change a Purpose, so without a task the text stays as it is.
- skeptic-design-1.md #3: "**Update `proposal.md` "Modified Capabilities"** to list these three. It names only `multi-object-storage-read`." — RESOLVED (`proposal.md` lines 24-27)

### Criterion drift
Unchanged. The quoted sentence is identical to the one recorded in round 1.

### Verdict: REFUTE

The design itself is sound and I ask for no change to D1-D10. What remains is contract text. Round 1 listed three specs; that list was incomplete, and I give the remaining places here.

### Change Requests
1. **Scope the remaining union scenarios to a source that is not `newest`.** Each of these is true today for any source with `objectMatch`, and false once `newest` ships, because a `newest` read covers one object and never reports objects left out:
   - `multi-object-storage-read`, "Fan-out is bounded and truncation is explicit" (main spec lines 88-108): "WHEN 201 objects match THEN the first 200 in key order are read, and create and a run both report that objects were left out", and the infer scenario over 201 objects. The new capability says "however many match". Add a MODIFIED delta: the object-count and total-size bounds and the left-out report apply unless `refreshMode` is `newest`; the page bound, the single-object size cap and the deadline still apply, and in `newest` mode a page bound that is hit fails the read (`object-storage-refresh-mode`).
   - `connector-spi`, scenario "A multi-object fetch that left objects out" (line 62): "an `s3` or `gcs` source with `objectMatch` matches 201 objects ..." gives `truncated` true and 200 objects read. Exclude `newest`.
   - `pipeline-run-truncation-reporting`, scenario "A multi-object source that leaves something out advises" (line 173, `objectMatch: prefix` over 250 objects) and scenario "Objects left out, rows under the cap" (line 345, "matches 250 one-row objects"). Exclude `newest`.
   Add the last two capabilities to "Modified Capabilities" in `proposal.md`.
2. **Close the open Purpose item from round 1.** Add to task group 5 a direct edit of the `## Purpose` of `openspec/specs/gcs-source-connector/spec.md` and `openspec/specs/s3-source-connector/spec.md`, done when the specs are synced: "reads one object, every object under a prefix or matching a glob, or only the newest of those".

### Non-blocking notes
- Clearing rows on a source change (D7, 4.2) does not cover a request in flight. `SourceDetailPanel.handlePreview` has no guard, so a slow preview of source A can land after the user picks B and show A's rows and "Read <key>" under B. Object reads may take up to 15 s, so this is more likely than for REST. Ignore an answer whose source is no longer shown, and test it.
- Single-object previews: `fetchInUnit` returns raw rows, and `nested-json-flattening` ("Source preview agrees with schema and rows") says "no preview column holds a nested object". The endpoint already does this today, but this change puts it in front of users for the first time. Task 4.3 only looks at it. Flattening the preview rows would settle it; otherwise record it as a known gap.
- D7 does not state the wire form of `writtenAt`. State ISO-8601 UTC.
- `ObjectStorageDriverCore.scala`, `ObjectSelection.scala` and `ObjectUnionRead.scala` are well under 400 lines; `SourceDetailPanel.tsx` is the file where [C4] will apply.
