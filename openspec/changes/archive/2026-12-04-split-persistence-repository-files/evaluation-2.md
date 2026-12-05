## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD: 2492ed11313a54fdbf7530c1aceae836ef9a14cf (base af2a9bbeaa4202f63c9ce7df8748910acccf4d63, resolved live;
origin/main has not moved). All evidence below is my own fresh run. Scripts and outputs are in
`/home/matt/Development/helio/.concertino/scratch/HEL-1982/eval1/`: `evalcheck2.py`, `c2-run.txt`, `bytecode_refs.py`,
`c2-bytecode.txt`, `dis-c1.txt`, `dis-head.txt`, `c2-srcscan.log` and `c2-e2e.log`.

### Phase 1: Spec Review — PASS
Issues: none.

Cycle 1's change request is resolved:
- The 11 whole-line and 8 partial dead imports in the six originals are gone.
- My dead-import rescan of the six originals and the 21 traits finds 0 dead non-implicit imports at HEAD.

The orchestrator's D1a amendment is applied consistently in `design.md`, `tasks.md` C2 and `workflow-state.md` C2.
It allows import lines with unused non-implicit selectors removed, and never allows removing implicit-bearing or
wildcard imports. The trait files' dead selectors are pruned under it.

`PipelineRunStateOps` is renamed to `PipelineLastRunOps`. Apart from evidence text, nothing outside
`evaluation-1.md` names the old trait; see the note below. The docs pointer now reads
"`PipelineWriteOps.scala`, `create`".

Tasks 4.x (merge from main, epic-id grep, naming the e2e specs) are still open. They are delivery-phase tasks.

### Phase 2: Code Review — PASS
I updated my independent checker (`evalcheck2.py`) for the amended D1a. Text outside the class body must be
byte-identical except for imports. Every import line in an original must be a base line, or a base line with
selectors removed in their original order, where each removed selector is unused, non-implicit and not a wildcard.
A dropped whole line must contain no used, implicit or wildcard name.

Result: CLEAN.
- Chunk multisets are equal in all 6 groups (16/25/45/46/60/53, with 0 missing and 0 extra).
- Every trait has a valid header and its class-body import first, holds only defs, and has no `implicit`.
- Widening matches cross-file references.
- SQL-literal multisets and pool/transaction token totals are equal.

Red runs of the new import logic:
- Dropping `import PipelineRepository.instantColumnType` from PipelineStepRepository.scala goes red.
- Dropping the used `Future` selector goes red.
- Adding a foreign import `scala.util.Random` goes red.

Dropping a whole import line from a trait file is allowed by design, so this checker does not flag it. That case
is covered by compilation and by the bytecode check below.

Bytecode, using my `bytecode_refs.py` (base and HEAD compiled fresh, `compile; Test/compile` both `[success]`):
- The external references of every group match base, with exactly cycle 1's 29 residuals. Those are 24 per-trait
  `lambdaDeserialize` bootstraps and 5 PipelineStepRepository lambdas that now capture `this` because of an outer
  pointer on a `{ case }` class, with identical semantics.
- No resolved implicit or overload changed after the import pruning.

Why I did not re-run the full `testFull`:
- I compiled 259d776, the tree whose full 6-shard `testFull` I ran in cycle 1 (990 suites, 11758 tests,
  byte-identical to the baseline), and HEAD.
- I compared the complete `javap -c -p` disassembly of all 312 classes in `persistence/pipelines` and
  `persistence/sources`, with constant-pool indices stripped and the old trait name mapped to the new one.
  0 classes differ. The commit changes no other main or test source.
- The compiled code the suite exercises is therefore instruction-for-instruction the code it already passed
  against, so re-running it would measure nothing new.
- What bytecode cannot cover is tests that read source text. I listed every test spec that reads `src/main`
  sources and ran all 8 at HEAD: CredentialSurfaceEnumeration, CuratedDecodeGuard, OutputKindDrift,
  RestRateLimitRetry, RestSourceConstructionSite, SchemaFieldStructuralGuard, ShareTokenGeneration and
  SqlEgressSocketFactories. 8 suites and 66 tests passed. The run was fresh (JUnit XMLs written at run time,
  "Run completed in 5 seconds"), and 66 equals the baseline count for those suites.

Gates at HEAD:
- `check:scala-quality`, `check:node-root-encoding` and its selftest, `check:schemas` and `check:openspec` are all
  clean or pass.
- The largest code file is 346 lines (NodeSnapshotRepository.scala); every touched or new code file is at or under
  400 lines.
- `git diff af2a9bbea HEAD -- backend/src/test frontend e2e` is empty.

Issues: none blocking.

### Phase 3: UI Review — N/A (e2e smoke run anyway, as the AC requires)
No UI-trigger paths changed.

I ran the e2e smoke I deferred from cycle 1:
- Setup: `npm ci` in `frontend/` and at the root. I started the servers through `start-servers.sh` with
  `DATABASE_URL=jdbc:postgresql://localhost:5432/helio_hel1982` in the same command. Both server processes were
  started fresh from the worktree at 16:47, after the HEAD commit at 16:33, so this was not a reused stale server.
  The run used Playwright with 2 workers and `DEV_PORT=7414` / `BACKEND_PORT=10321`.
- Specs (10):
  - e2e/hel1907-edit-source-settings.spec.ts
  - e2e/hel1648-pipeline-scoped-source-sample.spec.ts
  - e2e/hel910-pipeline-to-dashboard-flow.spec.ts
  - e2e/hel1628-source-sample-label.spec.ts
  - e2e/hel1080-dataset-row-grid-live.spec.ts
  - e2e/hel1087-form-submit-path.spec.ts
  - e2e/hel1605-row-delete-confirm.spec.ts
  - e2e/hel908-trunk-reorder-order.spec.ts
  - e2e/hel1007-multi-root-reorder.spec.ts
  - e2e/hel1822-auto-run-trigger-badge.spec.ts
- Coverage: data-source read/write, row and append/write-back, step reorder and splice, pipeline create, run and
  auto-run paths.
- Result: 26 passed (2.0 min), exit 0, no flakes. The 28 throwaway users were cleaned up from the lane DB.
- No insight or ask spec was in the set, so no keyless restart was needed.
- Servers were stopped with `stop-servers.sh` and both ports are free.

### Overall: PASS

### Non-blocking Suggestions
- `evidence/modifier-changes.txt:12` still lists `PipelineRunStateOps.scala` as a file referencing
  `PipelineRepository.pipelinesTable`. Rename it to `PipelineLastRunOps.scala` with the next evidence touch. It is
  evidence text only; the rename itself is recorded at line 125.
- `PipelineRunReadOps` still holds `insertAssertions`, a write. This is cosmetic.
