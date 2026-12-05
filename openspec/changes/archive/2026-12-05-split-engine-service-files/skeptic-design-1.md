## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD `af2a9bbeaa4202f63c9ce7df8748910acccf4d63` (base; change dir untracked). Artifacts: ticket.md,
proposal.md, design.md, tasks.md, workflow-state.md.

### What I verified (with evidence)

- **Line counts**: `wc -l` on the nine files gives 1010/711/538/526/509/475/471/422/401, matching the ticket and design.
- **Structure table spot-checks**: engine members (`grep -nE '^  (private|def|...)'`): `withRowCap` 223, `execute` 226,
  `evalOneStep` 284, `structuralRank` 356, `executeTree` 407-664 (258 lines, matches), `requiredConfigProblems` 665,
  `loadRows`/`loadRowsWithStats` 674/680, `makeContext` 859, loaders 888-1010. The engine class has no `val` members; its
  constructor params (and `implicit ec`) are what traits need. Line budgets for the D4 grouping work out under 400 for
  every file (engine main file about 315, tree-walk trait about 345; SucceededWrites about 380 with
  `onUnblockedRunSuccess` 64-378 kept; WorkspaceContextComputations about 378 after join hints 401-538 plus the three
  constants only they read, `MaxColumnsPerNameBucket`/`MaxJoinHints`/`MinDistinctForFullConfidence`, lines 458/509/534).
- **Precedent**: `gh pr view 1371` is OPEN (not merged), so its design.md is not on main and a cold executor will not see
  it. Its design (rule D1 "Imports and implicits" (a)-(c)) codified class-body imports and file-level import subsets;
  this design says it "reuses its method" but does not restate those rules.
- **Class-body imports present in this change's classes** (`grep -n '^\s+import '`):
  `PipelineProposalService.scala:68 import PipelineProposalService._`;
  `PipelineRunExecutor.scala:44-46 import support.{...}`, `import terminal.{...}`, `import succeeded.onUnblockedRunSuccess`;
  `PipelineRunSucceededWrites.scala:51-52 import support.truncatedReadsToJson`, `import terminal.{...}`;
  `PipelineService.scala:96 import support.{audit, toSummaryResponse}` (`support` is a class `private val`, line 77);
  `InsightRenderService.scala:72 import InsightRenderService._`.
- **Protected access**: `WorkspaceContextService.scala:417` (inside the data-source/type entry builders D4 moves to a
  trait) calls `contentFieldNames`, `overflowStructuredFieldNames` and `SampleColumnLimit`, which are `protected` in
  `WorkspaceContextComputations` (lines 47, 99, 105). A trait self-typed on `WorkspaceContextService` is not a subclass
  of `WorkspaceContextComputations`; Scala 2 refuses protected access there.
- **PipelineService companion**: 173 lines (303-475); its `private val log = LoggerFactory.getLogger(getClass)` (305) is
  used by `classifyDbError` (log.warn/log.error) and `classifyPsqlException` (log.error). There are 46 `PipelineService.x`
  references / imports across `backend/src`.
- **Source-scanning guards** (`git grep` of file names, plus test files reading `src/main`):
  `ExistenceNotLeakedRows.scala` keys `Forbidden(` construction counts by file name (`PipelineRunExecutor.scala` -> 2,
  lines 199/210 admission; `PipelineService.scala` -> 1, line 289; `InsightRenderService.scala` -> 1, companion 372);
  `RestSourceConstructionSiteSpec` (whole-tree scan, pointer comment only); `CuratedDecodeGuardSpec` (whole-tree walk).
  The design's generic D5.4/D6 re-point rule plus the full test run covers these.
- **Pointer in another sub-wave's file**: `PipelineStepRepository.scala:1178` (a 5a file) cites
  `PipelineRunSucceededWrites.scala` "(the binary-refs write key)". D4 allows moving binary-ref extraction out of that
  file; D6 says production-code pointers are updated; C3 forbids touching 5a's files.
- `@tailrec` only at `PipelineService.scala:432`, a local def (no trait finality issue). No `protected` members in the
  other eight classes.
- ACs: before/after counts (1.1/4.7, C7), no behaviour change (D1-D5), sharded testFull + quality + schema drift + e2e
  smoke (4.3-4.6), every touched file at or under 400 (C4, 4.7). All ACs have a task.

### Verdict: REFUTE

The approach (self-typed mixins, vals stay, bytecode plus verbatim proof) is sound and the line budgets work. Four
specific gaps would leave a cold executor guessing at exactly the risk points the orchestrator named (implicit/EC
resolution, init order, logging), or contradict the constraints.

### Change Requests

1. **State the import rule explicitly (design D1/D2, proposal "Permitted non-move edits", D5.1).** Five classes have
   class-body imports (listed above), two of them from constructor params (`support`, `terminal`, `succeeded`) and one
   from a class `private val` (`PipelineService.support`). Add: (a) a trait body's first statements are exactly the
   class-body import line(s) of its base class that the moved members need, verbatim, never hoisted to file level and
   never new; (b) the member imported from becomes `private[pkg] val` (a stable path through the self-type), listed;
   (c) a new file's file-level imports are a subset of the base file's lines (non-implicit selectors may be pruned;
   wildcard and implicit-bearing imports never removed). Add "repeated class-body import" to the permitted non-move
   edits and make the verbatim checker (D5.1) verify (a) and (c).
2. **Cover `protected` members (D2/permitted edits).** `WorkspaceContextService.scala:417` uses three `protected`
   members of `WorkspaceContextComputations` from code D4 moves into a self-typed trait, which will not compile. Pick
   one and say so: widen `protected` to `private[workspace]` (or `private[services]`) and list it, or have the new trait
   extend `WorkspaceContextComputations` (state the resulting linearization). The current rule only permits
   `private` -> `private[pkg]`.
3. **Pin the `PipelineService` companion mechanism and its logger (D1/D2/D4).** The D2 "vals stay" rule speaks only of
   class members. Extend it to objects: the companion's `log` stays and keeps its logger name
   (`...PipelineService$`). Moving `classifyDbError`/`classifyPsqlException` into a new helper object with its own
   `getLogger(getClass)` changes the logger category, and the external-reference multiset would show it only as an
   "explainable" extra `getLogger` call. Either (a) mix a trait into the companion (`object PipelineService extends
   PipelineServiceLaneChecks`), which keeps all 46 `PipelineService.x` references unchanged with no forwarders, or
   (b) move only the log-free helpers (`validateLaneReference`, `resolveRootTrunkAnchor`, `descendantStepIds`, about
   105 lines with scaladoc, which is enough to reach about 370). State which, and forbid a second logger.
4. **Resolve two constraint contradictions.** (a) Tasks C2 (and the `workflow-state.md` C2 text) say "traits hold only
   `def`s", but D2/D4 move `private val` constants into a parent trait `WorkspaceContextJoinHints`. Write the exception
   into C2. Note that these are typed non-`final` vals, so they are trait-initialised fields, not inlined constants;
   the proof is the `$init$` order comparison. (b) D6 says production-code pointers are updated, but
   `PipelineStepRepository.scala:1178` is a 5a file (C3). Say that pointers in other sub-waves' or HEL-1961's files are
   recorded, not edited, or keep binary-ref extraction in `PipelineRunSucceededWrites.scala`, the other half of D4's
   "or the reverse", so that the pointer stays true.

### Non-blocking notes

- `ExistenceNotLeakedRows.scala` (272 lines) is a per-file-name count of `Forbidden(` sites. In the D4 grouping the
  `PipelineRunExecutor` sites (199/210) stay in admission and `InsightRenderService`'s is in the companion, so no edit
  should be needed. Name it in task 1.2's hit list anyway, so that a different grouping still re-points it.
- `DashboardAuthoringService` builds local `MdcPropagatingExecutionContext(ec, ...)` implicits next to the class `ec`.
  The D2 per-call-site EC check is the right proof. Have the executor list those call sites explicitly in 4.2.
- Task 1.4's "main checkout scratch" should name `/home/matt/Development/helio/.concertino/scratch/HEL-1984/`.

### Follow-up triage items

None.
