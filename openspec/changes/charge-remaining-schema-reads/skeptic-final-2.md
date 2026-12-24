## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed commit: a913c45550b45889d73a5938c278df9019b26cdf, against 1d03d8b9fe18424fe3a6397cb50608cdcb6a1d45 (resolved live; main has not moved).
The code is that of 8e3d043b5; the last commit adds only evaluation-5.md.

### What I verified (with evidence)

- **AC 1, "avoids the parse or is charged".** Read in the code: `*` no longer selects `inferred_schema`. What is left under `infrastructure/` is
  writes, SQL projections and counts, and two bad-shape fallbacks (only a write outside the app can cause them). Every reader of a list goes
  through `StoredSchemaLists`, `SourceListReads` or `PatchSetSourceStates`. I listed every claim site and followed each into its caller. The stored
  drift baseline is compared in SQL and never read on the analyze path.
- **AC 2, the inventory.** `inventory.md` is delivered and agrees with what I read. `StoredSchemaReadSiteSpec` pins the read sites by file and count.
- **Round 1's change request (undo half done).** Met. `PatchSetUndoService` calls `liveStates` after the conflict check and before `restoreAll`; the
  restorers use those states. `PatchSetAllOrNothingSpec` has the two-edit case on a full pool and the since-too-wide case, both with a working retry.
- **The code added since round 1** (`PatchSetForwardLists`, `openForState`, `surrender`, `discardingStates`, inline-root costs). I read all of it.
  The one-sum rule matches what is held, and `discardingStates` restores the pool, `stateBytes` and `largestBrief`. The committed mutations
  (`t83`, `t93`) turn the matching cases red.
- **Specs, run by me:** 1,021 passed, 0 failed, 3 canceled (gated measurements). They are the patch-set, wide-schema, sources-list, stored-schema,
  schema-unit, drift, charge and assistant-wide specs. `sk2/run1.txt`.
- **Probes of my own** (temporary specs, removed; `git status` clean), wide source of 25,000 columns:
  - A set of a wide rename and a pipeline create over it that then fails on a second delete of one pipeline: rename and create rolled back, pool empty.
  - A full pool: that set is refused 503 whole; an ordinary rename and create is applied and undone; the wide set then applies and undoes.
  - A rename and a delete of one source: preview and apply agree, and both prior states carry all 25,000 columns.
  - Six rounds of six concurrent applies, previews and lists: only 200 and 503, plus one list broken because its source was renamed mid-stream (as
    specified). The pool was empty after every round.
  - Three probe expectations of mine were wrong, none a defect: undo of two renames of one source is 409 (the rule is in `PatchSetUndoConflictCheck`,
    which this change does not touch); a list was 422 only because my first pool was smaller than one batch; and the broken list above.
  - Output: `sk2/probe.txt`, `sk2/probe3.txt`, `sk2/probe3b.txt`.
- **Heap on this code**, `-Xmx1536m`, 256 MiB other live data, one JVM each, no OutOfMemoryError (`sk2/heap.txt`). It agrees with `measurements.md`.
  | scenario | answers | peak above baseline |
  | --- | --- | --- |
  | `patch-apply3` | 200 x3 | 428.0 MiB |
  | `patch-sqlroot1` | 200 | 426.6 MiB |
  | `analyze3-5steps` | 200, 503, 503 | 154.0 MiB |
- **Gates:** `check:scala-quality`, `check:openspec`, `check:spec-structure`, `check:schemas`, `check:migration-versions`,
  `check:test-temp-dir-hygiene` all exit 0. No migration. No touched main file over 400 lines. No frontend file changed, so no design judgment.

`sk2/` is `/home/matt/Development/helio/.concertino/scratch/HEL-2239/sk2/`.

Not done by me: the full suite (I read the shard summaries in `evidence/s9-suite-shards.txt` and evaluation-5's count, 15,196 passed, on the same code),
and a comparison of bodies with a running main. I started no servers.

### Verdict: CONFIRM

### Non-blocking notes

- To name in the PR (evaluation-5's list, which I agree with): the busy, retryable outcome of an assistant apply when the pool fills between its check
  and its apply; what main could do beside a Sleeper-sized rename and this cannot; 422 instead of 400 for a too-wide inline REST reply in a patch
  set; the uncharged derived lists of concise analyze, `validate-expression` and the Output check; about 44 ms more for a page of 200 sources; an undo
  of a Sleeper-sized rename needs about 950 MiB, less than on main.
- Also name: wide reads now take one of the user's 4 schema slots, without waiting. A user with wide sources who sends more than 4 such requests at
  once (sources list, analyzes, capabilities, patch sets) gets a 503 whose text speaks of "REST or BigQuery source reads". It is retryable and
  needs a source over the ordinary size, but the wording does not fit these routes.
- A page that lists a wide source breaks if that source is renamed or refreshed while it is streamed. This is specified; the client must reload.
- `WideSchemaAnalysisBodySpec` compares each streamed body with the response formats applied to the new service's own values. It proves the writer, not
  equality of those values with main. Other specs cover the values. No report compared bodies with a running main.
