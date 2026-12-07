## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: 0ddc63eb25daa899d41bc522891cc35e38e0c019 (base b4a3078c8, resolved live). Commits: 82e38b036 (red tests +
red evidence) then 0ddc63eb2 (implementation). Red-before-implementation order (C12) holds in history.

### Phase 1: Spec Review — PASS

- AC1 (count only live Outputs, same predicate): `OutputStandingOps.pipelineFedDashboardIds` (OutputStandingOps.scala:56-70)
  splices the shared `OutputStanding.Predicate` constant with `#$`, not a copy. PASS.
- AC2 (removed-only dashboard is `false`): DashboardPipelineFedFlagSpec covers owner (:88), named grantee (:99), and
  viewer-only creator (:108), plus parity with the panel list (`outputAccess: "removed"` for every output panel). PASS.
- AC3 (no extra per-dashboard query): DashboardListStatementCountSpec, independently re-run by me: owner and shared lists
  at 2 and 30 dashboards = (3 app, 1 privileged) each, so page-size independent. The before figure (5, 0) is the executor's
  committed evidence (evidence-statements-before.txt). I did not re-run it on the base. Whole request goes 5 to 4 execute calls. PASS.
- Constraint C15 (system-to-user-context mutation reds case (e)): verified independently with a more realistic mutation than
  the executor's: the caller's own `user.id` threaded into `withUserContext(callerId)`. Result: exactly case (e)
  "be true for a named grantee listing a dashboard whose Output is live" FAILED (`Some(false)` vs `Some(true)`,
  DashboardPipelineFedFlagSpec.scala:135). The other 7 passed. Case (e) is the only guard against this regression, and it fires. PASS.
- Mutation 1 (predicate splice replaced by `AND TRUE`), re-run by me: the three removed-only cases go red (:93, :104, :114).
  Matches the executor's claim.
- Tasks all checked and match the diff. The old `DashboardRepository.pipelineFedDashboardIds` is deleted, and its one other
  caller (DashboardSharedListRoutesSpec block 2) is migrated with `Set(dash)` kept. The schema description and the spec
  delta (mobile-dashboard-meta-line) reflect the new rule. No scope creep. No migration.

### Phase 2: Code Review — PASS

Gates (fresh, in WORKTREE_PATH):
- Backend, related shard: DashboardPipelineFedFlagSpec, DashboardListStatementCountSpec, DashboardSharedListRoutesSpec,
  PanelOutputStandingRoutesSpec, PanelOutputAccessSeamSpec, AskAccessStandingSpec, OutputHistoryQueryCountSpec:
  7 suites, 33 tests, 0 failed.
- Backend, `com.helio.api.routes.dashboards.*` + `com.helio.services.dashboards.*`: 37 suites, 304 tests, 0 failed, 0 aborted.
- Not run: the full `sbt testFull` (1,259 test files). Under lane constraint C5 I ran it as shards scoped to the touched
  and related code, and test compilation of the whole tree succeeded in the mutation worktree.
- `check:schemas`, `check:openspec`, `check:scala-quality` (clean, soft warnings only, none in touched files),
  `check:spec-structure`, and prettier on the schema and change dir: all pass. No `frontend/**` files changed, so the
  frontend lint/test/build gates do not apply.

Review:
- System context is justified in the method's doc comment, the same reasoning as the existing `liveOutputIds`. Its input
  is the already-admitted page ids, and it returns only a subset of those ids. This satisfies CONTRIBUTING's "every
  bypass call site explains why it is safe".
- DRY: the predicate is reused, not copied, and the SQL shape matches the `DashboardChangesRepository.dataQuery` precedent.
- No dead code: `UserId`/`PanelRepository` are still used elsewhere in DashboardRepository.
- File lengths: OutputStandingOps 74, DashboardPipelineFedFlagSpec 153, DashboardListStatementCountSpec 84 (new),
  DashboardSharedListRoutesSpec 203, DashboardService 319. All are under ~400.
- Tests are meaningful: both mutations proven red (above).

### Phase 3: UI Review — PASS

Triggered by `schemas/**` (description-only change). The client code is unchanged: `DashboardRefreshLine` reads the list
flag before panels load, and `feedingOutputIds` skips removed panels afterwards. With the server flag now `false` for a
removed-only dashboard, the two sources agree by construction. The removed-only phone case itself is covered by the
server spec, not by an e2e.
- Live regression check: started lane servers (lane DB helio_hel2002) via start-servers.sh, `assert-phase servers` PASS,
  then ran e2e/hel1646-skeleton-refresh-slot.spec.ts (2 workers, DEV_PORT=7434): 11/11 passed. That covers a pipeline-fed
  slot reserved in the skeleton at 375/430, light/dark, markdown-only with no slot, in-app switches, and delete-last.
  Servers stopped via stop-servers.sh and the ports were confirmed free.
- No console-error or breakpoint concerns: there is no client change.

### Overall: PASS

### Non-blocking Suggestions
- No test isolates the pipeline half of the predicate: a creator who keeps dashboard-editor standing but loses
  pipeline-editor standing. It is covered transitively because the shared constant is HEL-1863's tested predicate.
  A case here would guard against a future edit that inlines only half of it.
- The executor's C15 mutation used "a grantee user id", not the caller's own id. My re-run with the caller's id, the
  realistic regression, confirms the same result.
- Process note (from the executor's own admission): one shell redirect on a first red sbt run (scratch red1.out), against
  the brief's no-redirect rule. It has no effect on the diff.
- Harness note: the lane DB helio_hel2002 did not exist at evaluation time. I created it (`createdb`, per the brief)
  before start-servers.sh succeeded.
