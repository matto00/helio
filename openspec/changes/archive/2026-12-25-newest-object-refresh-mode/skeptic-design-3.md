## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 6f3ac786c23fb7e140d53b4ec284b85da5b6619a (planning artifacts uncommitted). `prior-reports.sh`: `READY count=2`.
Read-only review of the artifacts, the main specs and the code; no tests or servers were run.

### What I verified (with evidence)
- All MODIFIED requirements compared word by word with the main specs (script): every name exists in main, only the intended words differ, no text or scenario is lost. `openspec validate newest-object-refresh-mode --strict`: valid.
- Searched `openspec/specs` for `objectMatch`, "matching objects" and "objects left out". Every statement that is false for `newest` now sits in a delta, apart from the wording nits below.
- D4 against `ObjectSelection.matching`: early stop at `want`, `listBoundHit` when page 10 names another. One shared walk with no early stop for `newest` fits; exactly 10 pages does not trip the bound.
- D3 against `GcsBucketSession.ref`/`ListFields` and `S3ListingXml.entry` (`once`): both have room for an optional time field, and neither reads one today.
- D5 against `ObjectUnionRead.read` and `ObjectStorageDriverCore`: test uses `first`, and infer, fetch and preview use `select`. A selection of one with `leftOut = false` leaves `objectsRead` unset. The read stays pinned to the listed version.
- D6 against `MultiObjectMessages.withoutObjectPrefix`, `isMessage` and `SourceReadLimits.isLimitError`: one strip point, so the planned registration is enough.
- D7 against `SourceRefreshPreviewOps.preview` (`findByIdOwned`), `previewGcs` and `SourceDetailPanel.handlePreview` (its `else` branch says "Preview is not supported"; nothing clears rows on a source change): the design describes today's code correctly.
- D8 against `refreshGcs`: the schema is written only on `Right`, by `source.id`.
- Ticket ACs map to tasks: `same` refresh and failure 1.1; newest rule 3.1 and 3.3; vendor parity and no-new-object 3.5; empty prefix 3.2; default unchanged 1.1. Driver's additions: 3.2, 3.5, 4.2.
- `ticket.md` against the scratch copy of the Linear text: only headings, punctuation and labelled additions differ.

### Stated selection criterion
"Time, not name: names do not sort by date in general (`export-9` against `export-10`, `12-31-2026`), and "the export that just landed" is what the user means."

### Prior change requests
- skeptic-design-1.md #1: "**Add a delta for `object-storage-format-parse`.** `openspec/specs/object-storage-format-parse/spec.md:71-72` says a connector that reads several objects "MAY put the failing object's position in front of the message, and SHALL otherwise forward it unmodified". D6 puts `The newest object: ` in front of parse errors. That is not a position, so the design breaks this SHALL as written. Modify "Curated errors only" to allow it. HEL-583 changed this same requirement when it added the position prefix." — RESOLVED (the delta adds "or the newest of several," and "or that it is the newest object,")
- skeptic-design-1.md #2, first part: "**Add deltas for `gcs-source-connector` and `s3-source-connector`.** The first requirement of each enumerates the config fields and says that with `objectMatch` "the source reads every matching object". With `refreshMode: newest` that is false, and the new field is missing from both lists. Add the optional `refreshMode` (needs `objectMatch`; see `object-storage-refresh-mode`), and correct "every matching object" and "(or the matching objects)"." — RESOLVED (both deltas add the field and "or the newest of them")
- skeptic-design-1.md #2, second part: "Check both Purpose lines too." — RESOLVED (task 5.3)
- skeptic-design-1.md #3: "**Update `proposal.md` "Modified Capabilities"** to list these three. It names only `multi-object-storage-read`." — RESOLVED (`proposal.md`, "Modified Capabilities" lists all three)
- skeptic-design-2.md #1, lead: "**Scope the remaining union scenarios to a source that is not `newest`.** Each of these is true today for any source with `objectMatch`, and false once `newest` ships, because a `newest` read covers one object and never reports objects left out:" — RESOLVED (its three parts, next)
- skeptic-design-2.md #1, part 1: "`multi-object-storage-read`, "Fan-out is bounded and truncation is explicit" (main spec lines 88-108): "WHEN 201 objects match THEN the first 200 in key order are read, and create and a run both report that objects were left out", and the infer scenario over 201 objects. The new capability says "however many match". Add a MODIFIED delta: the object-count and total-size bounds and the left-out report apply unless `refreshMode` is `newest`; the page bound, the single-object size cap and the deadline still apply, and in `newest` mode a page bound that is hit fails the read (`object-storage-refresh-mode`)." — RESOLVED (delta: "With `refreshMode: newest` the object-count and total-size bounds and the report of objects left out SHALL NOT apply: one object is read, and reaching the page bound fails the read"; both 201-object scenarios are scoped)
- skeptic-design-2.md #1, part 2: "`connector-spi`, scenario "A multi-object fetch that left objects out" (line 62): "an `s3` or `gcs` source with `objectMatch` matches 201 objects ..." gives `truncated` true and 200 objects read. Exclude `newest`." — RESOLVED (delta: "with `objectMatch`, not `refreshMode: newest`,")
- skeptic-design-2.md #1, part 3: "`pipeline-run-truncation-reporting`, scenario "A multi-object source that leaves something out advises" (line 173, `objectMatch: prefix` over 250 objects) and scenario "Objects left out, rows under the cap" (line 345, "matches 250 one-row objects"). Exclude `newest`." — RESOLVED (both scoped, and a new scenario "A newest source leaves nothing out")
- skeptic-design-2.md #1, closing: "Add the last two capabilities to "Modified Capabilities" in `proposal.md`." — RESOLVED (`proposal.md`: "`connector-spi`, `pipeline-run-truncation-reporting`: ...")
- skeptic-design-2.md #2: "**Close the open Purpose item from round 1.** Add to task group 5 a direct edit of the `## Purpose` of `openspec/specs/gcs-source-connector/spec.md` and `openspec/specs/s3-source-connector/spec.md`, done when the specs are synced: "reads one object, every object under a prefix or matching a glob, or only the newest of those"." — RESOLVED (task 5.3 names both files and the text)

### Criterion drift
Unchanged. The quoted sentence is identical to the one recorded in rounds 1 and 2.

### Verdict: CONFIRM

### Non-blocking notes
- Wording, `pipeline-run-truncation-reporting` delta: "WHEN a run reads every match of a source (not `refreshMode: newest`) that matches 250 one-row objects" contradicts its own THEN (200 were read). Write "a run reads a source without `refreshMode: newest` that matches 250 one-row objects".
- `multi-object-storage-read`, "Exactly at the limit" ("all are read") is a union scenario too. The requirement text above it settles the meaning; add the same qualifier while the delta is open.
- Some existing texts give union advice that does not help in newest mode: `TimeoutAdvice` ("match fewer objects") and `cells`/`budget` ("The matched objects' rows ..."). Check how they read for a single newest object while doing task 2.4.
- Single-object previews show nested JSON unflattened, against `nested-json-flattening` ("no preview column holds a nested object"). The endpoint does this today, but this change is what first shows it to users. The design records it as a known gap and a follow-up. If flattening the preview rows is as small as `previewHead` for REST suggests, fixing it here is better.
- `SourceDetailPanel.tsx` (388) and `SourceReadLimits.scala` (397) are near 400 lines; [C4] applies.
