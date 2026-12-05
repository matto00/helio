## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed head: 3aca61a7977b8acf2aae913ac3fd0b8d418c6853 (merge of origin/main bbf7e3311 at f6c06f5a0 plus one evidence commit).
Review base (resolve-review-base.sh, live): bbf7e331137b5f2e2939ac00021923a25781761c.
Note: origin/main has since moved to 1c0faea99 (HEL-1983, sub-wave 5b). It touches no file in this diff and no file in
the five packages; `git merge-tree HEAD 1c0faea99` is clean. Re-merging before delivery is the orchestrator's call.

### Phase 1: Spec Review — FAIL

- AC "re-measure, record before/after": evidence/line-counts-before.txt and line-counts-after.txt. PASS (PR body not
  written yet).
- AC "no behaviour change; routes/JSON/SQL unchanged; no public API/JSON/migration change": PASS, re-proved
  independently (Phase 2).
- AC "testFull in shards, same test count; scala quality, schema drift, e2e smoke": PASS on the gates themselves. The
  e2e smoke evidence misstates its own coverage (Change Request 3).
- AC "every created/touched file <= ~400 lines": PASS for every source file (largest is InsightRenderService.scala at
  383). docs/live-draft-preview.md (802 lines, 802 at the base) got 2 pointer lines edited. It is a doc, not a source
  file, and it did not grow. Not blocking.
- Tasks 1.1-4.7 are all ticked and match the tree.
- Scope: only the nine files, 16 new same-package files, one doc pointer edit and the change dir. No test file,
  backend/project/test-suite-weights.tsv, HEL-1961 file or other sub-wave file is touched. C3 holds:
  docs/live-draft-preview.md was also edited by 5a (bbf7e3311), on different lines, and it is not a split file.
- **Constraint C7 is violated.** The committed `openspec/changes/split-engine-service-files/ticket.md:27` contains the
  wave-5 parent's ticket id, inside the path `.concertino/runs/<wave-5 parent id>/evidence/pending-escalation.md`. C7
  and tasks.md say this id is "never written anywhere in the branch, commits or PR". Commit messages, the branch name
  and every other diff line are clean, and the cleanup epic's id appears nowhere. (Change Request 1.)
- The design said DashboardAuthoringService builds local `MdcPropagatingExecutionContext` implicits. Verified false at
  the base: `git show af2a9bbea:.../DashboardAuthoringService.scala` mentions `MdcPropagating` only in scaladoc (lines
  45 and 85). The only wrapping is in AuthoringTelemetry.scala:118, which this change does not touch and which is
  byte-identical in bytecode. The executor's finding is correct, and split-method.txt records it as a deviation.

### Phase 2: Code Review — FAIL

Gates I re-ran myself (backend/** only changed; no frontend/** change, so the npm lint/format/jest/build gates do not
apply):

- `sbt testFull` at the merged head, 6 exact-partition shards, on lane DB helio_hel1984, `-J-Xmx3g`, nice 19, every
  shard exit 0:
  - shard 0: 146 suites, 1384 succeeded
  - shard 1: 166 suites, 2822 succeeded, 3 canceled
  - shard 2: 171 suites, 1885 succeeded, 1 canceled
  - shard 3: 171 suites, 1808 succeeded, 1 canceled
  - shard 4: 171 suites, 1916 succeeded
  - shard 5: 171 suites, 1998 succeeded
  - Totals: 996 suites, 11813 succeeded, 5 canceled, 0 failed, 0 aborted. This matches the executor's
    test-shards-merged.txt exactly. All run-path suites and the source-text guard specs are in it.
- **The "5 canceled" are not a behaviour difference.** All five are opt-in measurement tests gated by
  `assume(... HELIO_MEASURE ...)`:
  - OutputFilteredMetricMeasurementSpec "reports p50/p95 before vs. after (report-only; HELIO_MEASURE=1)" x3
    (OutputFilteredMetricMeasurementSpec.scala:50)
  - DatasetWriteSubmitLatencySpec "add no more than 500 ms (median of 20)..." (DatasetWriteSubmitLatencySpec.scala:226)
  - RunPathHeapSpec "stay at or under 192 MB..." (RunPathHeapSpec.scala:331)

  The same five canceled at the base too: before-shard1 has 4 and before-shard5 has 1, in the executor's base logs. The
  per-shard placement differs only because main's 6 new suites re-balanced the partition.
- `npm run check:scala-quality`: clean, exit 0. `npm run check:schemas`: in sync, exit 0. `npm run check:openspec`:
  clean, exit 0.
- **Bytecode comparison re-run at the merged head.** origin/main changed SourceReadLimits/RunLimits in the same
  package, so the af2a9bbea class snapshot was no longer a fair base. Instead I compiled main bbf7e3311 (detached
  scratch worktree, now removed) and the head, then ran the committed bytecode-compare-script.txt over them. Its output
  is byte-identical to the executor's evidence/bytecode-compare.txt:
  - external-reference multisets equal apart from the same 26 explained residual lines
  - `<init>` putfield order equal
  - all 46 ExecutionContext call sites resolve the same `ec`
  - getLogger counts equal
  - 598 other classes in the five package dirs byte-identical (javap)

  I also compared raw `.class` bytes over the WHOLE backend: 4648 classes at main, 4662 at head. Every class outside
  the five split package directories is byte-for-byte identical, including every caller of PipelineService's
  companion helpers and every subpackage. The 63 differing files are all group classes in those directories. Only
  renamed anonfun/JoinCandidate classes and the new traits are added or removed.
- **Verbatim checker re-run** (committed check-split-script.txt and scalamembers-script.txt, against
  `git show af2a9bbea:`): RESULT clean, output identical to check-split-output-merged.txt. I confirmed separately that
  the nine originals are unchanged between af2a9bbea and main (`git diff af2a9bbea bbf7e3311 -- <nine>` is empty).
  My own extra mutation (one character of the `"repairing"` literal in AuthoringStreamingOps.scala) went red with 3
  findings, so the checker is not vacuous.
- **Spot-checks against `git show af2a9bbea:<path>` ranges.** Each of these base blocks appears exactly once,
  verbatim, in its new file:
  - executeTree 376-655 in EngineTreeWalkOps
  - onUnblockedRunSuccess 61-371 in RunSucceededWritesChain
  - computeJoinHints 462-535 in WorkspaceContextJoinHints (listed widening of roundToFourDecimals applied)
  - streamAttempt 363-397 in AuthoringStreamingOps (listed widening applied)
  - validateLaneReference 363-407 in PipelineServiceLaneChecks
- Class-body imports are repeated verbatim: RunExecutorSuccessOps.scala:17-19 and RunSucceededWritesChain.scala:23-24.
- Type safety, security, error handling: no logic changed (bytecode-proved). N/A beyond that.

Issues:
- **Dead imports (checklist: "No dead code — no unused imports").** I compiled the head with
  `-Wunused:imports -Xmaxwarns 5000` in a detached scratch worktree. The 25 files of this change carry about 355
  unused import selectors. The nine files at main carry 20 (PipelineProposalService 2, WorkspaceContextService 18), so
  about 335 dead imports are introduced. Per file:

  | File | Unused selectors |
  |---|---|
  | PipelineRunSucceededWrites | 34 |
  | WorkspaceContextService | 29 |
  | InProcessPipelineEngine | 27 |
  | PipelineProposalService | 23 |
  | WorkspaceContextEntryOps | 21 |
  | EngineFileParseOps | 21 |
  | WorkspaceContextPipelineOps | 20 |
  | EngineTreeWalkOps | 19 |
  | PipelineServiceLaneChecks | 18 |
  | RunExecutorSuccessOps | 16 |
  | ProposalResolveOps | 16 |
  | PipelineRunExecutor | 15 |
  | ProposalStructureOps | 14 |
  | RunSucceededWritesChain | 12 |
  | ProposalDryRunOps | 11 |
  | ProposalCreateOps | 11 |
  | EngineSourceLoadOps | 11 |
  | AuthoringStreamingOps | 10 |
  | PipelineEngineTypes | 9 |
  | InsightRenderTypes | 6 |
  | WorkspaceContextComputations | 3 |
  | PipelineService | 3 |
  | WorkspaceContextJoinHints | 2 |
  | DashboardAuthoringService | 2 |
  | InsightRenderService | 2 |

  modifier-changes.txt item 5 says this was deliberate: originals keep ALL imports and new files copy whole base import
  lines with selector lists untouched. Design D1(c) allowed pruning non-implicit selectors. The sibling sub-wave 5a
  design required it ("non-implicit imports/selectors are pruned from originals and traits (no dead imports)"). Pruning
  a compiler-reported unused, non-implicit, non-wildcard selector cannot change resolution, and the existing bytecode
  comparison would prove that. (Change Request 2.)

### Phase 3: UI Review — N/A

No trigger matched: no frontend/**, ApiRoutes.scala, schemas/** or openspec/specs/** change.

e2e question from the orchestrator:
- e2e/hel666-single-assistant-entry.spec.ts is the dashboard proposal-apply spec (propose_dashboard, then Review, then
  Accept, which applies). e2e/hel665-message-composer.spec.ts exercises a real converse, which assembles the workspace
  context.
- Both are quarantined in playwright.config.ts `testIgnore` (lines 95-100, HEL-951/HEL-960: `getByLabel("Message")`
  never found at /chat) and need a real ANTHROPIC_API_KEY. My attempt to run them (servers via start-servers.sh, then
  stopped with stop-servers.sh) returned "No tests found".
- So leaving them out of the smoke was correct and unavoidable. No other non-quarantined e2e spec calls
  `/api/pipelines/apply-proposal`, `/api/proposals/apply`, `/api/workspace/context` or `/api/authoring`.
- PipelineProposalService, DashboardAuthoringService and WorkspaceContextService therefore have no e2e smoke coverage.
  They are covered by testFull and by the bytecode identity above.
- The evidence text is still wrong (Change Request 3).

### Overall: FAIL

### Change Requests

1. **C7: remove the wave-5 parent's id from the branch.**
   `openspec/changes/split-engine-service-files/ticket.md:27` contains it in the run-dir path
   `.concertino/runs/<id>/evidence/pending-escalation.md`. Replace that path with wording that carries no ticket id,
   e.g. "the 5c group in the wave-5 parent run's pending-escalation.md (main checkout)". Then confirm that
   `git diff <base>...HEAD`, `git log --format=%B <base>..HEAD` and the branch name contain neither the wave-5
   parent's id nor the cleanup epic's id.

2. **Prune the dead imports this change introduces.**
   - Compile once with `set Compile / compile / scalacOptions ++= Seq("-Wunused:imports", "-Xmaxwarns", "5000")`, in a
     detached scratch worktree so the lane's target dir is not disturbed.
   - In the 25 files listed above, remove exactly the selectors the compiler reports as unused. Never remove a wildcard
     import, an implicit-bearing import or a class-body import (D1 a/b). If a full prune of the originals is judged
     out of scope, at minimum the originals must report no more unused selectors than at the base (2 and 18).
   - Re-run the verbatim checker. Extend rule (c) to cover originals: a pruned selector is allowed only if it is
     non-implicit. Re-run the bytecode comparison against main: its output must stay identical to the current
     bytecode-compare.txt.
   - Commit both outputs, plus the before and after `-Wunused:imports` counts, under evidence/. Every file stays at or
     under 400 lines (pruning only shrinks files).

3. **Correct the e2e and test-total evidence so it states what actually ran.**
   - evidence/e2e-smoke.txt says run 1 covered "7 spec files" and that coverage includes "workspace assistant/composer
     (hel666, hel665)". The run log has 5 spec files, and neither hel665 nor hel666 ran: both are quarantined in
     playwright.config.ts:95-100. Fix the count, remove the hel665/hel666 claim, and add one line saying that proposal
     apply, workspace context and authoring have no runnable e2e spec (quarantined, and real-key only). Their proof is
     testFull plus the bytecode identity.
   - evidence/test-shards-merged.txt has a broken line, "JUnit totals merged: suites=0 tests=0 {}". Fix it or delete
     it.
   - The same file says "11818, all passed". The actual result is 11813 succeeded plus 5 canceled. The five are the
     HELIO_MEASURE `assume`-gated measurement tests named in Phase 2, canceled identically at the base. State that.

### Non-blocking Suggestions

- line-counts-after.txt says "Every file this change creates or touches is at or under 400" and then lists
  docs/live-draft-preview.md at 802. Say "every source file" to remove the contradiction.
- Follow-up triage items (do not file):
  - (a) the quarantined hel665/hel666 specs leave the assistant converse and proposal-apply paths with no runnable e2e
    coverage;
  - (b) docs/live-draft-preview.md still cites stale line pointers (`PipelineRunExecutor.scala:144`,
    `PipelineService.scala:254-263`) that the executor noted already did not match the base.
