## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit: 193826e9ee61e5082d4ded95b8deca57f9537ae3, against main 649078483.

### Phase 1: Spec Review — FAIL

Issues:

1. The sources list and the rename answer can read, and hold, far more than they charged. The spec (`source-read-limits`, "The sources list streams
   wide column lists in bounded batches") says the lists are streamed "in batches of a fixed maximum of columns and name characters", and that what the
   page holds at once is charged. `SourceListReads.place` (line 146) picks the segmented read by column count only. A list of at most 20,000 columns whose
   names are longer than one batch's 4,000,000 characters is packed as a whole list, alone in its batch, and read in full.
   Probe (temporary spec, removed), 20,000 columns x 1,500-character names on an empty 352 MiB pool:
   `Packed(0,0)`, 30,000,000 name characters in one batch (limit 4,000,000), charged 39,947,152 bytes, `heldBytes` of that batch 243,388,576: about 6x under.
   Such a list needs no odd write: flattened names repeat their parent key, so one long parent key over many leaves is a small reply. A rename has the same
   gap, because `claimOne` charges one batch. The list route is the one the ticket calls worst, and this read is again (mostly) uncharged.
   `SKILL.md` line 53 and design D5 state the same bound.

Everything else checked is met:
- The inventory is delivered, and its classes match the code read. No row read loads the column (`*` has no list), and `fromDomain(ds, columns)` forces a source.
- Tasks are all marked done and match the code. No migration, no frontend change, the create/config-edit shape is untouched. Constraints C1 to C4 hold.
- Heap claims re-run on this commit (`-Xmx1536m`, synthetic rows, one JVM each), no OutOfMemoryError: `analyze3-5steps` 200/503/503, peak 146 MiB;
  `context3` 200 x3, 165 MiB; `list3-3wide` 200 x3, 17 MiB; `patch-apply3` 200 x3, 456 MiB. They agree with `measurements.md`. The other scenarios and
  the list timings were read from the committed evidence, not re-run.

### Phase 2: Code Review — FAIL

Gates, run by me on this commit: `sbt testFull` on the lane DB in 8 shards, 15,050 passed, 0 failed, 25 canceled. Green: `check:scala-quality`,
`check:openspec`, `check:spec-structure`, `check:schemas`, `check:migration-versions`, `check:test-temp-dir-hygiene`, `format:check`. No frontend file changed.

Issues:

2. A SHALL of the spec has no test: a patch-set edit's charge "SHALL be held until the patch-set request's response is marshalled, for a preview, an apply
   and an undo alike". Confirmed by mutation: with `PatchSetRoutes.scala` put back to main's `schemaUnits.scoped`, `PatchSetWideSourceSpec` stays green
   (all 9 of its cases). It is the fix that closed a stop point (two wide sets building their bodies at once), so a silent revert matters.

Judgment on the points the executor raised:
- `schemaHold` untested: a change request (2 above).
- Concise analyze does not charge derived lists: accepted. The spec asks for that charge only where the lists go into the response, and D4 says so. See the
  first suggestion for what stays open.
- Patch-set body and journal row outside the charge: accepted. Proposal, design D7 and Risks name them; they are measured; and since the unit is held until
  marshalling, three concurrent applies peak like one. The limit left is a slow client's unsent body, which `measurements.md` states.

No other findings on DRY, types, error handling, security (all SQL is parameterised; owner scope kept in every statement) or file length (largest touched
file 392 lines, not grown).

### Phase 3: UI Review — PASS

Lane servers on 7671/10578 and the lane DB, a throwaway user, one 3-column and one 60,000-column source.
- API: list (chunked) and rename answers equal the stored lists for both sources. An ordinary rename has a content length. Refresh, full and concise analyze,
  capabilities, context-analyze and workspace context (the wide pipeline shows its `stepsError`, the ordinary one its columns) are all 200 and correct.
  Patch-set preview, apply and undo carry 60,000 columns and restore.
- Browser: the sources page lists both renamed sources; the source detail shows its three fields; the pipeline page shows the renamed step's columns and
  the Output. The only console error is the schedule 404 of a pipeline with no schedule.
- The rename and refresh were done through the API, not by clicking. Byte identity with main was not compared against a running main; it rests on the
  body specs (green above). Breakpoints were not checked: no frontend file changed.

### Overall: FAIL

### Change Requests

1. `backend/src/main/scala/com/helio/services/sources/SourceListReads.scala:146`: read a list in segments also when its names alone exceed one batch,
   i.e. `if (c.columns > OrdinaryLists.MaxColumns || c.nameChars > ListBatchNameChars)` gives `SourceColumns.Ranged`. `readListRange` already cuts at the
   name limit, so nothing else should need to change; `claimOne`'s one-batch charge is then right too. Correct the comment above `SourceColumns.Ranged`
   ("wide list") and the "at most 20,000 columns are packed" sentence of design D5. Red first, in `SourceListWideSpec`: a source of 20,000 columns or fewer
   with more than 4,000,000 name characters is answered byte for byte, no read of it returns more than the name limit (plus one name), for the list and
   for a rename.
2. Add a test that fails when the preview, apply or undo route releases its unit before the response is marshalled (each of the three). Any form that goes red
   on the mutation above is fine: a pool or unit that records when it was given back against when the response was built, or, if that is not practical, a
   source guard in the style of `StoredSchemaReadSiteSpec` that these handlers use `schemaHold` and never `scoped`. Record the red run.

### Non-blocking Suggestions

- Concise analyze, `validate-expression` and the Output check at a node project with no meter. A long chain of `rename`/`cast` steps over a Sleeper-sized source
  therefore builds one uncharged vector per step (about 30 MiB each by the design's own 48 bytes a column), where the full analyze refuses. It is no worse than main and outside
  the spec, but `withLists` could pass a meter over its claim. Name it in the PR.
- `PatchSetApplyForward.scala:33`: the closing parenthesis of `applyOne`'s parameters lost its two-space indent.
- An ordinary sources page of 200 sources takes about 44 ms longer than on main (138 against 94 ms, 6 statements against 3). Name it in the PR.
