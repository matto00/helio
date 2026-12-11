## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 5c7d94cb2aaff22fff198c9e81dc69edc09b5a6b (executor commit 34bf2d59e plus the merge from main).
Base resolved live with `resolve-review-base.sh <wt> main origin`: 0c65851a6 (HEL-2035). The evaluator reviewed
34bf2d59e only. Everything below was re-run on the merged head, not taken from the evaluator's report.

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` printed READY. I read the driver constraints first and kept to them: no .env read,
  lane DB `helio_hel2048`, Playwright with 2 workers, sbt run as `nice -n 19 sbt -J-Xmx3g`, servers stopped afterwards.
- **The merge does not touch this change.** `git diff 34bf2d59e 5c7d94cb2 --name-only` has no Home, panel,
  `PublicPanelListResolver`, `OutputStanding` or `PanelProtocol` path.
- **AC1: the panel list carries the kind with no extra request.**
  - `OutputStandingOps.liveOutputKinds` is the same single standing SQL, with `o.kind` added.
  - `PublicPanelListResolver` takes liveness from the map's keys and the kind from its values. Only a live
    `OutputPanel` gets `outputKind`.
  - `panel.schema.json` gained the `outputKind` enum. `OutputKindDriftSpec` now pins it to the canonical kinds.
  - Two seam fixtures were updated: `viewer-panels-response.json` and `removed-panel-list.json`.
  - The frontend adds no fetch.
  - **Fresh sbt shard on head:** the 3 new specs, `OutputKindDriftSpec`, `SharedDashboardPanelsSeamSpec`,
    `PanelOutputAccessSeamSpec`, `PublicRouteOwnerIdLeakSpec` and `ShareTokenPublicAccessSpec`. Result: 8 suites,
    38 tests, 0 failed. The guard printed `[HEL-2048 count] 12 output panels: app=0 priv=34`, which matches the base
    pin.
  - **Live API:** for a dashboard I seeded with one Output panel of each of the 7 kinds, the panel list returned all 7
    `outputKind` values. The owner's key set was the base set plus `ownerId` and `outputKind`.
- **AC2: a distinct glyph per kind, legible in both themes.** I judged this in the running app (ports 7480/10387) on
  the 7-kind dashboard, and rearranged the layout so all 7 glyphs were shown across two captures.
  - The glyphs are Table, Hash, ChartColumn, LayoutGrid, ChartGantt, ScrollText and Sparkles. All 7 differ and all are
    recognisable at 16px in light and dark at 1280.
  - At 390 they are still legible in both themes.
  - Screenshots (persisted):
    - `.../runs/HEL-2048/evidence/.concertino/scratch/HEL-2048/skeptic-thumb-1280-light-a.png`
      (table, metric, chart, collection)
    - `.../skeptic-thumb-1280-light-b.png` and `.../skeptic-thumb-1280-dark-b.png` (timeline, markdown, insight, table)
    - `.../skeptic-thumb-390-dark-b.png` and `.../skeptic-home-390-light.png`
  - **Tokens.** No CSS changed. The glyphs reuse the existing `home-thumb__icon` class (colour token) and
    `ICON_SIZE.md`. Parity with the pre-change chart glyph is exact.
  - No console errors on Home.
- **AC3: hel1578 is unchanged and passes.**
  - `git diff 0c65851a6...HEAD -- e2e/hel1578-home-changed-dot.spec.ts` is empty.
  - Fresh Playwright run on head: `hel2048-home-output-kind-glyph.spec.ts` (4 cases: 1280/390 × light/dark) plus
    `hel1578-home-changed-dot.spec.ts` (5 tests) gave 9 passed, with lane DB and 2 workers.
- **Frontend gates on head:**
  - `jest src/features/home`: 20 suites and 133 tests passed.
  - `npm run typecheck`: clean.
  - `eslint --max-warnings=0` on `features/home` and `panels/types`: clean.
- **Disclosure to public and share viewers.** No new information is exposed.
  - The public `output-meta` route (`PublicOutputMetaResponse`, `OutputProtocol.scala:132-141`) already gives the same
    callers `kind`, along with config and schema.
  - The new field is narrower: live panels only, and nothing at all on a removed panel.
  - `PanelListOutputKindSpec` asserts literal per-audience key sets (owner, creator, viewer grantee, share token,
    anonymous) of exactly base plus `outputKind`, and that a stranger still gets 404. It passed in my shard.
- **C2 (rolling deploy).** I read the resolver: a `Left` decode only drops the hint and logs a WARN, and `isRemoved`
  uses keys only. `PanelListUndecodableKindSpec` passed.

### Verdict: CONFIRM

### Non-blocking notes

- **Glyph overflow at 390 px.** The 16px glyph that spills past thin story blocks predates this change; it is the
  HEL-2030 sizing. The diff to `IconThumbnail.tsx` changes only *which* icon is drawn. `showIcon`, the block geometry
  and `ICON_SIZE.md` are untouched, so the same overflow happened with the old ChartColumn glyph. This is not this
  change's defect. Report it to the orchestrator as a possible follow-up if wanted.
- **`panel.schema.json` grows from 404 to 409 lines.** CONTRIBUTING:24's budget is for "source files". HEL-2028
  (5e4b57e25) took this same schema from 328 to 404 lines without a split, and `workspace-context.schema.json` is at
  586. I accept the design.md reading. If the owner rules that schemas are in budget, the `$ref` split in design.md is
  a one-line change.
- **Red-first evidence.** There is no separate red commit, because the hook refuses red tests; the red run is committed
  as `red-run.txt`. This does not undermine the red-first evidence. Every new assertion targets something that did not
  exist on base (`outputKind` on the response, the schema property, `data-glyph`, `IconBlock.outputKind`), so each is
  red on base by construction. The one guard that is green on base (statement count) was independently mutation-proven
  red by the evaluator on a base worktree (priv=35, standing statement ×2).
- **ChartColumn has two meanings.** It now stands both for a `chart` Output and for an Output panel of unknown kind
  (removed or unbound). This is documented in `outputKindGlyphs.ts` and acceptable, but a removed panel cannot be told
  apart from a chart in the preview.
- **Evidence path doubling.** The persisted evidence paths are nested oddly (`evidence/.concertino/scratch/...`)
  because `persist-evidence.sh` was given absolute scratch paths. The files are present.
- **Cleanup.** My seeded user (`e839f50f-...`) was deleted by exact id with `buildUserDeleteSql` (count 0 afterwards).
  Servers were stopped with `stop-servers.sh`.
