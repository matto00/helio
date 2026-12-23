## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `acdc0c3188f67aa367beb06ac86ba5fecbd35568`. Diff base resolved live: `resolve-review-base.sh` returned `4f50199c2b88e85197c31e4825711aa8fe3b555a` (exit 0). That is origin/main HEL-2227, and the branch contains it.

Evidence dir: `/home/matt/Development/helio/.concertino/runs/HEL-2238/evidence/.concertino/scratch/HEL-2238/skeptic/` (called `EV/` below). All probes ran in a throwaway `git worktree add --detach` under scratch, which was removed afterwards. They used a private DB, `helio_hel2238_skeptic`, which was created and then dropped. The lane DB `helio_hel2238` did not exist when I checked.

### What I verified (with evidence)

- **Stored-list reads on the create, validate/apply and patch-set preview/apply paths.** I read the full diff of every main-source file.
  - All six ownership-only sites now call `findByIdOwnedWithoutSchema`: `PipelineCreateWrites` `:104` and `:194`, `PipelineWriteOps.create:61`, `ProposalResolveOps.resolveExistingSource`, `ProposalDryRunOps.validateSourceReference`, `PatchSetPipelineResolvers:124` and `PatchSetPreviewPipelineProjection:89`.
  - `PipelineRootDryRun.Spec.Existing` no longer reads a list.
  - A list is read only through `StoredRootSchemas.withLists`. It is gated on Outputs in create (`withRootSchemas`), in the proposal dry run (`ProposalDryRunOps:50`) and in the patch-set dry run (`PatchSetPipelineResolvers:172`). It reads each distinct id once.
  - The remaining full-row reads I found with `git grep` are the ones `files-modified.md` lists as leftovers: secondary/join sources, `StepReferenceChecks:98` (secondary ownership), `attachRoot`, analyze and `schemaAtNode`. None of them is a create root.
- **The projected read's mechanism.** It is a `SimpleDBIO` on a forward-only, read-only prepared statement with `setFetchSize(2000)`, run inside `ctx.withUserContext`, which is `.transactionally`. Autocommit is off, so the driver uses a cursor. The query has an explicit `owner_id` predicate, and the precount has one too. Rows fold into a `VectorBuilder`.
  - The measured peak supports the claim of no buffering: the Sleeper-shaped read alone peaks at 63.1 MiB (`red-evidence/t14-…656710-16.evidence.txt`).
  - RLS is not exercised: specs run on the privileged context, as for `findByIdOwned`. That is the repo's known gap, not new here.
- **Equivalence with today's parse.** `schemaFieldOf` is factored verbatim out of `schemaFieldJsonFormat.read`, with the same canonicalisation and WARN. The `nullable` CASE matches `Some(JsBoolean)` / else `None`. The shape check rejects exactly what the spray read rejects. **One exception breaks equivalence; see CR1.**
- **Release and hold-and-wait.** `StoredRootSchemas.claimAndRead` runs `work.transform { hold.close() }` on every outcome, including a thrown one, and `close` is idempotent. Too-wide returns before a hold exists. The claim is the step's only waiting acquisition and comes after the inline roots. `sqlRowsClaim` does not wait once the unit is open.
- **New specs are green at HEAD.** I re-ran StoredRootReadCountsSpec, StoredRootClaimSpec, StoredSchemaProjectedReadSpec, StoredRootHoldAndWaitSpec and FirstRunStoredRootReadsSpec: 40 succeeded, 0 failed (`EV/newspecs-head.txt`).
- **The heap proof measures what it says.** `StoredRootHeapSpec` samples live heap (gc'd) above a baseline at `-Xmx1536m`, with 256 MiB of other data and the production pool.
  - Existing root with a rename step and an Output on the step: 355.4 MiB on main, 83.7 MiB after (`t13-…finalsample-existing`, `t32-…existing`). Both return 201 with `refusedByPool=false`.
  - Inline root: 289.7 MiB after, against main's 283.5–319.6 MiB. It ends in the same 422 as main.
- **C4.** The recorded answer exists: `events.jsonl` line 22 is `escalation.answered`, `answer=not-applicable-ship`, `escalation_id=HEL-2238-1798029205653-f127f1`. Its provenance is in the notes below.
  - `measurements.md` and `files-modified.md` state the ruling, with numbers, and say the Sleeper figures come from a synthetic 656,710 x 16-char row.
  - The inline after-peak (289.7, and the evaluator's 258.5) is under 319.6, so there is no regression.
- **Bad-shape behaviour change.** A create or dry run that reads no list no longer fails on a malformed stored list. With Outputs, a bad shape falls back to today's full read and fails as today (`StoredRootSchemas:81`). This is stated in `files-modified.md` for the PR.
- **Test hooks in production.** `DataSourceRepository.SchemaParseCounters` adds two `@volatile var` no-op lambdas, `private[helio]`, called on every full parse and every projected read. See the notes.
- **File lengths.** Measured with `wc -l`; the largest main file is `PipelineService.scala`, 380 → 382. New files are 113 (`DataSourceStoredSchemaOps`) and 92 (`StoredRootSchemas`), and specs are 154 or less. Nothing crosses about 400.

### Verdict: REFUTE

### Change Requests

1. **A stored column name outside the Basic Multilingual Plane (an emoji, for example) makes every create, validate or apply with Outputs over that root fail with a false busy 503. On main it succeeds.**
   - Root cause:
     - The precount counts name characters with Postgres `length(e.v->>'name')`, which counts code points (`DataSourceStoredSchemaOps.scala:38`).
     - The projected read counts them with Java `name.length`, which counts UTF-16 units (`DataSourceStoredSchemaOps.scala:75`). A supplementary character is 1 in Postgres and 2 in Java.
     - So `nameChars > maxNameChars` at `:76` fires on a list that has not changed. It returns `StoredSchemaRead.Grew`, and `StoredRootSchemas.scala:87` maps that to `SourceRowsBusyMessage`.
     - This happens on every attempt, so "try again shortly" never helps.
   - Probe: a scratch spec seeding `[{"name":"score 😀","type":"integer"},{"name":"plain","type":"string"}]`, run twice at HEAD with the same result.
     - The precount gives `StoredSchemaSize(true,2,12)` against 13 Java chars.
     - The projected read returns `Some(Grew)` instead of the fields.
     - `POST /api/pipelines` with an Output over the root returns **503** with "Server busy holding other source reads' rows…" (`EV/probe-run1.txt`, `EV/probe-run2.txt`).
     - The same route request on main 4f50199c2 returns **201** (`EV/probe-main.txt`).
   - Fix: count the same unit on both sides of the comparison. For example, use `name.codePointCount(0, name.length)` at `:75`, or count UTF-16 units in SQL. Keep `heldBytes`'s input consistent with whichever unit you choose.
   - Add a regression example to `StoredSchemaProjectedReadSpec` with a supplementary-plane name. Its current "odd names" case uses only BMP characters (`ü`, `✓`), which is why it passes. Also add one route-level example that is 201 on main and must stay 201. Show the new example red before the fix.

### Non-blocking notes

- **Who answered f127f1.** The record does not match the artifacts' wording. `events.jsonl:22` records the answer as `role=orchestrator`, `resolution_channel=self-approved`, `answer_source=agent-default`, 25 s after it was raised. `tasks.md` C4, `measurements.md` and `files-modified.md`'s "For the PR body" section all call it a "driver ruling". I did not re-litigate the ruling. Make the PR body describe who answered it as the log does, or point to a driver confirmation if one exists outside the log.
- **`SchemaParseCounters`** puts mutable global test hooks into production `DataSourceRepository`. They are harmless no-ops, but any `com.helio` code can set them, and a spec that forgets its `afterAll` reset leaks into other suites in the JVM. Consider confining the hooks to a test-only seam if a later change touches this code.
- **Leftover candidates** (already reported in `files-modified.md`): `resolveSecondarySourceSchemas`, and the secondary-ownership read `StepReferenceChecks:98`. The second is a full parse used only for ownership, so a join step naming a wide source still parses it uncharged on create. It could take the same `findByIdOwnedWithoutSchema` read.
