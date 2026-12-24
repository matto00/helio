## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed commit: df39676d8ca3b66a855c73ee0c0aed06c03550b8, against 1d03d8b9fe18424fe3a6397cb50608cdcb6a1d45 (resolved live).

### What I verified (with evidence)

- AC "avoids the parse or is charged": `*` no longer selects `inferred_schema`, and every remaining main-code use found with `git grep` is a
  write, a SQL projection, a claimed read, or the bad-shape fallback. Traced through `StoredSchemaLists`, `SchemaUnit.openFor`, `RowsHold`,
  `SourceListReads`, `PipelineDriftOps`, `PipelineFullAnalyze`, `PipelineContextAnalyzeReads`, config edit, refresh and the patch-set services.
- AC "inventory": `inventory.md` is delivered and agrees with the code I read. `StoredSchemaReadSiteSpec` guards new sites by file and count.
- The merge after the last full suite was not only scripts and docs. df39676d8 also brings HEL-1873, with `ContentSourceSupport.scala` and three
  specs. I compiled the merged tree and ran this change's specs plus those three: 370 passed, 0 failed, 2 canceled (the two gated measurements).
  Evidence: `sk-final1-run1.txt`. I did not re-run the full suite; CI should be the full run on this merge.
- Heap, `-Xmx1536m`, one JVM each, no OutOfMemoryError (`sk-final1-heap.txt`): `assemble3` 200 x3, peak 168.7 MiB; `list3-3wide` 200 x3,
  18.1 MiB; `analyze1-drift` 200, 119.1 MiB. They agree with `measurements.md`.
- `check:scala-quality`, `check:openspec`, `check:spec-structure`, `check:schemas`: exit 0.
- No frontend file changed, so there is no design judgment. I did not start the app and did not compare bodies with a running main; that rests on
  the body specs (green in my run).
- Undo of a patch set over a wide source on a full pool: probed with a temporary spec, now removed (`git status` clean). It fails, see below.

Evidence is under `/home/matt/Development/helio/.concertino/runs/HEL-2239/evidence/.concertino/scratch/HEL-2239/`. The probe source is
the file there whose name ends in `SkepticUndoProbeSpec.scala.txt`, its output `sk-final1-undo-probe.txt`.

### Verdict: REFUTE

### Change Requests

1. **A momentarily full pool leaves a patch-set undo permanently half done.**
   `PatchSetUndoRestorers.restoreDataSourceUpdate` (line 90) takes its claim in the middle of `PatchSetUndoService.restoreAll`, after later edits
   were already restored. A refusal there ends the walk.

   Probe: apply `[rename a 25,000-column source, create an Output]`, fill the pool, undo.
   - The answer is `200` with edit 0 `failed` and edit 1 `restored`: the Output is deleted, the rename stays.
   - Undo again on an empty pool: `409 "edit 1 (output create): output ... no longer exists"`. The user can never finish the undo.

   Main took no claim on this path, so this failure is new. It also breaks this change's own spec: `source-read-limits` lists "a patch-set
   data-source edit's prior state" among the reads refused "with the pool's busy refusal (503)". Refresh, config edit, rename and apply all claim
   before the first write; undo is the one that does not. A source that became too wide since the apply has the same result, without any load.
   The existing case "restore nothing on undo while the pool is full" has a single edit, so it cannot show this.

   Required:
   - Claim and read the list of every data-source `update` edit in the set after the conflict check and before `restoreAll` restores anything.
     Read each source once, and let the restorer use the held state.
   - A refusal answers the route's normal `503` (or `422` too wide) and restores nothing, so a retry works.
   - Red first: the probe's two-edit case. On a full pool it is 503 with the Output still there and the name unchanged; the same undo on an empty
     pool then restores both edits. Update the single-edit case, which pins `200` / `failed`.
   - Say in design D7, in the spec delta (a scenario) and in `SKILL.md` line 53 (its 503/422 list has only patch-set preview/apply) that undo is
     refused whole.

### Non-blocking notes

- To name in the PR, as evaluation-2 says: concise analyze, `validate-expression` and the Output check do not charge the lists their steps derive;
  a page of 200 ordinary sources takes about 44 ms more than main.
- A rename whose source is rewritten three times between the save and the answer's read gets the plain busy 503 although the name was saved
  (`SourceListReads.counted` after `update`). It needs concurrent writes, so I do not ask for a change.
