## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed tree: dd7ea5b03547990c29c4282b6d0d6e0d8e3f3dc7 (base; the change dir is untracked). cwd guard: READY.
I judged the current artifacts on their own merits and re-derived each claim from the tree.

### What I verified (with evidence)

- **Round-1 CR1 (guard labelling and failability) is addressed.** design.md Planner Notes, tasks.md 1.3 and 4.1, and
  standing constraint C1 now label the statement-count spec a GUARD. It counts both pools, asserts the standing
  statement exactly once, pins the total with `==` to the base count, and is mutation-proven by adding one statement.
  The mechanism exists. `CountingDataSource.wrap` for app and priv plus `StatementLog`/`StatementLabel` is used by
  `OutputHistoryQueryCountSpec.scala:43-46`. `OutputHistoryApiHarness` already builds `PublicDashboardRoutes`. No
  existing count spec covers the panel-list route: `DashboardListStatementCountSpec` has no `panels(`/`outputs(id`
  labels, and the history spec's `priv:select outputs(id)` (line 69) comes from `PublicPanelOutputResolver`, whose
  `liveOutputIds` call stays untouched.
- **Round-1 CR2 (liveness vs undecodable kind) is addressed.** D2 now returns `Map[String, String]` of raw kind text.
  Liveness is the map's keys, and decoding happens in the resolver (undecodable means no field plus a WARN).
  `liveOutputIds` is left untouched. Its callers today are `DashboardPanelStatusService:57`, `AskAccess:61`,
  `PublicPanelOutputResolver:58` and `isLive` (`OutputStandingOps.scala:73`), plus `PublicPanelListResolver:96`, the
  one being replaced. The SQL (`OutputStandingOps.scala:37-48`) is one statement under `withSystemContext`. Adding
  `o.kind` adds no statement.
- **Round-1 CR3 (red vs guard split, literal key sets) is addressed.** tasks.md 1.2 lists the red tests and 1.3 the
  guard. D3 requires literal per-audience key sets. The owner and the creator get `ownerId`/`meta.createdBy`, which
  matches the `ownerView` rule at `PublicPanelListResolver.scala:118`.
- **The drift-spec entry goes red on base.** `OutputKindDriftSpec.schemaKindEnum` fails with `no $path` when a path
  segment is absent (`OutputKindDriftSpec.scala:52-55`). An entry anchored to `outputKind.enum` in `panel.schema.json`
  is therefore red before the schema change.
- **Contract and write path hold.** `PanelResponse` has `outputAccess: Option[String] = None` (`PanelProtocol.scala:69`)
  and is `jsonFormat15` (line 269), so one more Option field makes `jsonFormat16`. `fromDomain` takes a defaulted
  `outputAccess` (lines 192-215), so other callers omit the new field.
- **Frontend claims hold.**
  - The `OutputKind` union has exactly the 7 kinds (`features/pipelines/types/output.ts:14-21`), so the exhaustive
    `Record<OutputKind, LucideIcon>` is compiler-enforced.
  - `OutputPanel` is at `features/panels/types/panel.ts:131-134` (280 lines, so no length issue).
  - `buildIconBlocks` already takes a story's lead member's `type` (`iconBlocks.ts:51-54`), so carrying `outputKind`
    the same way is the existing pattern.
  - `IconThumbnail.tsx` (75 lines) maps `output` to `ChartColumn` and draws it at `ICON_SIZE.md` with
    `home-thumb__icon`.
  - All 7 chosen icons (Table, Hash, ChartColumn, LayoutGrid, ChartGantt, ScrollText, Sparkles) are exported by the
    installed lucide-react. The installed version is 1.75.0 and the lock pins 1.86.0. Task 1.1 re-confirms after
    `npm ci`, and design.md now states the lock version.
- **The overlap with other lanes is now stated accurately.** `git diff --stat dd7ea5b03...feature/custom-dashboard-backgrounds/HEL-2029`
  touches `PublicPanelListResolver.scala` (+32/-), `viewer-panels-response.json` and `ChartPanel.tsx`, matching
  design.md's Risks section. The HEL-2035 branch touches none of this change's files.
- **Tasks cover every acceptance criterion.**
  - AC1 (field, schema, fixture, no extra request): tasks 2.1-2.3 and 1.2.
  - AC2 (distinct glyph, light and dark): tasks 3.2-3.3 and 4.2.
  - AC3 (hel1578 unchanged): task 4.3.
  - There are no placeholders or TBDs, and the spec deltas agree with the design.

### Verdict: CONFIRM

The design is sound and implementable as written. All three round-1 change requests are resolved in the artifacts.
The notes below are cheap clarifications the executor should apply. None of them is a design defect.

### Non-blocking notes

1. **The guard's label for the standing statement moves between base and head.** `StatementLabel.projection` names a
   select by its columns when there are three or fewer. Base `SELECT o.id FROM outputs ...` is `priv:select outputs(id)`.
   Head `SELECT o.id, o.kind ...` becomes `priv:select outputs(id,kind)` (`StatementLabel.scala:41-62`). A guard
   written on base that identifies the standing statement by label goes red at head with an unchanged total.
   - Recommended: identify the standing statement by its SQL text, such as a fragment of `OutputStanding.Predicate`
     (`resource_permissions rp ... role = 'editor'` within an `outputs` select). That keeps it stable across the change.
   - Otherwise, record the label edit explicitly in the implementation commit as a rename with the total unchanged, not
     a relaxation.
2. **No test is named for the C2 undecodable-kind path that task 4.1's "decode-failure marks removed" mutation must
   turn red.** The DB CHECK (`V141__outputs_kind_insight.sql:13`) prevents inserting a bogus kind, so no route-level
   seed can reach that path.
   - `OutputRepository` is a non-final class, and test subclasses exist (e.g. `OutputPatchGrantRecheckSpec`). A
     resolver-level spec can override `liveOutputKinds` to return a bogus kind. It should assert that the panel stays
     un-removed, carries no `outputKind`, and that the page is 200.
   - Add that spec to task 1.2's red list. Otherwise the mutation has nothing to fail.
3. Update `IconThumbnail.tsx`'s `TYPE_ICONS` comment, which says "the panel list does not say which kind of Output".
   It would be stale after this change.
4. Glyph legibility (Hash vs Table vs LayoutGrid at `ICON_SIZE.md` inside small blocks) remains a final-gate judgment,
   in both themes at 390 px.
