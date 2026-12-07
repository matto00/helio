## Evaluation Report — Cycle 2 (evaluation-2.md)

**What was reviewed**
- HEAD: 70b88c529e3d8f48b673eebac798353e51b99a8b.
- Commits since cycle 1: the fix commit bea45fbea and a merge of origin/main (70b88c529, which brings in HEL-2000).
- Base: 07c921cb059edbbb888cdc6ce6255e090c71b049, resolved live by `resolve-review-base.sh`.
- `git diff --stat 07c921cb0 HEAD -- backend/src/main backend/build.sbt backend/project` is empty. The branch carries no production, build or project change beyond main.

### Phase 1: Spec Review — PASS

**CR1 (cycle 1) is resolved.** I checked every comment in both lists against the code:

| Entry | Comment | Code it maps to | Verdict |
|---|---|---|---|
| `priv:select dashboards(row)` | dashboard owner lookup | `ApiRoutesCoreWiring.scala:120` registers `ResourceType("dashboard", id => dashboardRepo.findByIdInternal(...))`. The harness registers the same at `OutputHistoryApiHarness.scala:106`. `AclDirective.scala:106` calls it through `rt.ownerResolver` | Correct |
| `priv:select resource_permissions(exists)` | public/share grant check | `AclDirective.scala:136` calls `permissionRepo.hasPublicViewerGrant` on the anonymous branch (`ResourcePermissionRepository.scala:92`) | Correct |
| `priv:select panels(count)` | panel list total | `PanelRepository.findAllByDashboardId` `countAction` (lines 102-110), via `PublicPanelOutputResolver.resolvePanelOutput` | Correct |
| `priv:select panels(row)` | panel list page | `PanelRepository.findAllByDashboardId` `sliceAction`; `resolvePanelOutput:31` picks the panel from the page in memory | Correct |
| `priv:select outputs(id)` | HEL-1863 creator-standing check | `OutputStandingOps.scala:43`, via `isLive` | Correct |
| `priv:select outputs(row)` | the panel's bound Output | `findByIdInternal` | Correct |
| `priv:select outputs(id,config)` | compare config | `findConfigsByIdsInternal` (`PublicPanelHistoryResolver.scala:34`) | Correct |
| 3 history reads (both lists) | listRecent, nearest point, earliest point | `OutputHistoryService.forOutput` / `resolveBaseline` | Correct |
| Authenticated `set_config` x2 | per-transaction RLS context | per-transaction RLS context | Correct |
| Authenticated `outputs(row)` | `findById` | `OutputRepository.findById` | Correct |
| Authenticated `outputs(config)` | `findConfigById` | `OutputService.scala:218/236` | Correct |

The `assertStatements` scaladoc now matches its signature (cycle 1's non-blocking suggestion, also applied).

**Acceptance criteria**

| AC | Result | Evidence |
|---|---|---|
| AC1 | Met | The caps are the sizes of the named lists, and each name is correct |
| AC2 | Met | The few-vs-many assertions are unchanged |
| AC3 | Met | Proven in cycle 1 by my own two real-route mutations (extra read, then a read that stops running). No logic changed since, so they were not repeated. |

`DashboardListStatementCountSpec` and `PipelineContextAnalyzeQueryCountSpec` are still untouched. `CONSTRAINTS: []`.

### Phase 2: Code Review — PASS

**Spec run after the merge:**
```
cd backend && export DATABASE_URL=jdbc:postgresql://localhost:5432/helio_hel2003?user=matt DB_USER=matt && nice -n 19 sbt -J-Xmx3g -batch -Dsbt.server.autostart=false "testOnly OutputHistoryQueryCountSpec StatementLabelSpec DashboardListStatementCountSpec PipelineContextAnalyzeQueryCountSpec"
```
(spec names fully qualified in the real command)
- Result: `Suites: completed 4, aborted 0` and `Tests: succeeded 23, failed 0`. The hel1468 guard reports `failed=0 aborted=0`. Exit 0.
- Both project-path lines name this worktree.
- Every test name printed, so this was not a cache no-op.

**The merge did not change what the routes run.** The observed statements are identical to cycle 1:
- Authenticated route: app=4 / priv=3 at both 3 and 150 points, with the same 7-label sequence. The baseline-found path shows the same 6-label subset.
- Public route: priv=10 at both sizes, with the same 10-label sequence. No statement was added, removed or relabelled.

**Other checks**
- `check-scala-quality.mjs`: exit 0, no warning on any changed file. `OutputHistoryQueryCountSpec.scala` is 191 lines.
- No inline fully qualified names. The fix commit changes only comments and scaladoc.

### Phase 3: UI Review — N/A

There is no frontend, `ApiRoutes.scala`, schema or openspec/specs change.

### Overall: PASS

### Non-blocking Suggestions
- The new `dashboards(row)` comment line is about 170 characters. Wrapping it would read better, though no gate enforces a limit.
- The `(s._1 + s._2) should be <= *Bound` checks are now implied by the exact multiset check. Keeping them is harmless.
