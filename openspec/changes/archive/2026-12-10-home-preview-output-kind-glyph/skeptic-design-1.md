## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed tree: dd7ea5b03547990c29c4282b6d0d6e0d8e3f3dc7 (base; change dir untracked). The cwd guard returned READY.

### What I verified (with evidence)

- **D2 uses the statement the list already runs: confirmed.** `PublicPanelListResolver.scala:95-96` collects the bound ids and calls
  `outputRepo.liveOutputIds(...)` once per request. `OutputStandingOps.scala:37-48` is a single
  `SELECT o.id FROM outputs o JOIN pipelines pl ... JOIN dashboards d ... WHERE o.id = ANY($ids) AND <Predicate>` under
  `withSystemContext`. Selecting `o.id, o.kind` from the same statement adds no statement. No test overrides
  `liveOutputIds` (a grep of `backend/src/test` finds nothing), so moving `panelList` to a new method does not silently
  bypass a fake. The other callers (`DashboardPanelStatusService:57`, `AskAccess:61`, `PublicPanelOutputResolver:58`,
  `isLive`) keep working if `liveOutputIds` is left alone.
- **D3 adds no new disclosure: confirmed.** `output-meta` (`PublicDashboardRoutes.scala:143-154`) and the panel list
  (`:240-255`) both sit behind `authorizeResourceWithSharing("dashboard", ...)`. `output-meta` goes through
  `PublicPanelOutputResolver.resolvePanelOutput`, which refuses a non-live Output (`isLive`, same predicate) and then
  returns `kind` (`PublicPanelOutputMetaResolver.scala:28-40`). So every caller who could get `outputKind` on a live panel
  can already read the same kind through `output-meta`, and a removed panel gets it from neither route.
- **Writes ignore the field: confirmed.** `updatePanelRequestFormat.read` and `panelBatchItemFormat.read`
  (`PanelProtocol.scala:291-327`) read only `title/appearance/type/config(/id)`. `PanelResponse` is `jsonFormat15`, so
  one more `Option` field makes `jsonFormat16`, which is within the limit. Spray omits `None`, so other producers are
  unaffected.
- **The frontend does not drop the field: confirmed.** `panelService.fetchPanels` (`panelService.ts:33-38`) returns
  `response.data.items` as-is, and `useShelfContent` publishes those panels to `IconThumbnail` unchanged.
  `buildIconBlocks` currently carries only `type` (`iconBlocks.ts:47-62`). Carrying the lead member's kind for a story
  follows the existing pattern for `type`.
- **The seam spec goes red first: confirmed.** `SharedDashboardPanelsSeamSpec` compares the exact key shape per `type`
  and seeds a live `table` Output. Adding `"outputKind": "table"` to the fixture's output item turns the spec red until
  the server emits the field. helio-mcp's consumer only types `id/title/type/appearance/config`.
- **Schema placement: confirmed.** `panel.schema.json` top-level `additionalProperties: false` (line 101). `outputKind`
  belongs next to `outputAccess` (line 44), as D4 says. `public-panel-list-response.schema.json` uses `$ref`s
  `panel.schema.json`, so the field reaches it.
- **Existing exact key-set assertions do not break.** `PublicRouteOwnerIdLeakSpec`, `PublicDashboardRoutesSpec` and
  `PublicLayoutAndFormSchemaRoutesSpec` assert either "does not contain" or envelope/meta/layout key sets, never a
  panel item's full key set.
- **File length: acceptable.** `panel.schema.json` is 404 lines. CONTRIBUTING:24 sets the budget for "source files".
  HEL-2028 (`5e4b57e25`, merged today) took this same schema from 328 to 404 lines without a split, so there is
  precedent. D4 also has a `$ref` fallback. `PanelProtocol.scala` is 372 lines and grows by about 3, which stays under
  400.
- **Glyphs exist and do not clash: confirmed.** Table, Hash, ChartColumn, LayoutGrid, ChartGantt, ScrollText and
  Sparkles are all exported by the installed lucide-react. No existing kind-to-icon map exists to reuse (grep). Sparkles
  already means "AI" (`stepNarrowingOpTypes.ts:71`), which fits `insight`.
- **DB CHECK on kind: confirmed.** `outputs.kind` is CHECK-constrained to the 7 kinds
  (`V141__outputs_kind_insight.sql:13`).

### Verdict: REFUTE

The design is sound. The required revisions are about whether the proofs can actually fail, plus one internal
contradiction. All are cheap to fix in the artifacts.

### Change Requests

1. **The statement-count spec is a guard, not a red test. Label it and mutation-prove it** (design.md Planner Notes;
   tasks.md 1.3 and 4.1).
   - Problem: the spec pins the base count, so it is green on the base commit by construction. tasks.md 1.3 lists it
     among the tests whose "red run" gets committed, which it cannot be. tasks.md 4.1's mutations (revert the resolver,
     revert the glyph lookup) never show it can fail.
   - Risk: the statement that matters, `liveOutputIds`, runs on the privileged pool under `withSystemContext`. A harness
     that counts only the app pool would pass vacuously.
   - Required, in the artifacts:
     - (a) Mark the spec as a GUARD in its doc comment.
     - (b) It counts BOTH pools and asserts that the standing statement (identified by its SQL label, as in
       `OutputHistoryQueryCountSpec`) appears exactly once.
     - (c) Pin the count exactly (`==`), not `<=`, so a one-statement regression fails.
     - (d) Add a 4.1 mutation that adds a statement, for example a second batched `SELECT o.kind ...` or a per-panel
       kind read, and record the spec going red.
2. **Resolve the D2 contradiction between liveness and an undecodable kind.**
   - D2 says to return `Map[String, OutputKind]` with "live = the map's keys". It also says an undecodable kind is
     "omitted for that panel and logged at WARN, never a failed page".
   - With that type, an undecodable kind either drops the key, which turns a live panel into `outputAccess: "removed"`
     (a change to the HEL-1863 semantics), or throws.
   - Real-world trigger: in a rolling deploy, a migration widens the CHECK before an older instance's code knows the new
     kind. V141 did exactly this for `insight`.
   - Required: liveness comes from the row set alone, independent of decoding. For example, `Map[String,
     Option[OutputKind]]`, or the raw kind string decoded in the resolver.
   - Also replace "implement it on top of the new method, or leave it" with one decision. Recommended: leave
     `liveOutputIds` untouched, so its four other callers cannot change.
3. **Split tasks.md 1.3 into red-first tests and guards, and name what makes each red.**
   - Red on base: the kind/audience spec, the seam fixture change, the `OutputKindDriftSpec` entry (red only if its
     extraction is anchored to the new `outputKind.enum` path and fails while the path is absent), the jest
     iconBlocks/IconThumbnail tests and the new e2e.
   - Guards: the statement-count spec, and `hel1578-home-changed-dot` run unchanged.
   - The audience spec (D3) must state its expected per-audience base key sets explicitly. The owner and the panel's
     creator get `ownerId` and `meta.createdBy`; anonymous, share-token and non-owner grantees do not. "Base key set plus
     `outputKind`" must be asserted against literal sets, not derived from the same response.

### Non-blocking notes

- **Risk section understates the HEL-2029 overlap.** The HEL-2029 branch (`feature/custom-dashboard-backgrounds/HEL-2029`)
  already modifies `PublicPanelListResolver.scala` (the `storedLayoutFor` hunk, adding `dashboardBackground`) and
  `shared-test-fixtures/dashboards/viewer-panels-response.json` (envelope). Those are different hunks from this change's,
  so a textual conflict is likely small. But the Risks section claims only frontend files are shared. Name the two
  backend/fixture files. After merging from main, re-measure the pinned statement count.
- **lucide-react version.** design.md says lucide-react 1.75.0. That is what `node_modules` currently holds, but
  `package-lock.json` pins 1.86.0, and task 1.1's `npm ci` will install 1.86.0. Re-confirm the seven exports after
  `npm ci`. They are long-standing icons, so this is low risk.
- **Glyph legibility.** At `ICON_SIZE.md` inside small soft blocks, Hash vs Table vs LayoutGrid can read alike. Judge
  this at the final gate in both themes at 390 px. D5 already reserves a token-only CSS fix.
- **Removed panels.** A `removed` Output panel falls back to the chart glyph. That is correct per the spec, but a jest
  case should pin it.
