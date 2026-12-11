## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed commit: 34bf2d59e8348dc978a10887fd611e2f4ca68688. Base resolved live: dd7ea5b03547990c29c4282b6d0d6e0d8e3f3dc7.
Every executor claim below was re-checked; none was taken on trust.

### Phase 1: Spec Review — PASS
- AC1 (the panel list carries the kind, schema and seam fixture updated, no extra request): `PublicPanelListResolver` sets
  `outputKind` from `liveOutputKinds`, which is the same single standing statement with `o.kind` added.
  `panel.schema.json` and `viewer-panels-response.json` are updated. Every other `PanelResponse.fromDomain` caller
  passes nothing, so the field is omitted on every other route.
- AC2 (one distinct glyph per kind in the preview): `OUTPUT_KIND_GLYPHS` is an exhaustive `Record<OutputKind, LucideIcon>`
  with 7 different icons. The jest test checks that all 7 SVG outputs differ.
- AC3 (hel1578 unchanged and passing): `git diff base...HEAD -- e2e/hel1578-home-changed-dot.spec.ts` is empty. All 5
  of its tests passed on my run.
- The tasks are all checked and match the diff.
- Scope: the one file outside the plan is `shared-test-fixtures/panel-output-access/removed-panel-list.json`
  (executor deviation 3). It is needed, because `PanelOutputAccessSeamSpec` compares the real response to it. Its live
  item gains `outputKind` and its removed item has none, which matches the spec. Both of its consumers pass
  (`PanelOutputAccessSeamSpec` and the frontend `removedPanel.state.test.ts`).
- **C1, verified independently:** `PanelListStatementCountSpec` counts the app pool and the privileged pool separately.
  It finds the standing statement by its SQL text (`isStanding`) and asserts it runs exactly once. It pins both totals
  with `shouldBe` (==) to 0 and 34.
  - I added the spec to a throwaway worktree detached at base dd7ea5b03 and ran it: green, `app=0 priv=34`, standing
    statement once. The base pin is real.
  - Mutation in that scratch copy: `liveOutputIds` called twice. The guard went RED with `2 was not equal to 1` and
    `priv=35`. The guard can fail.
  - On head the guard passes with `app=0 priv=34`.
  - The scratch worktree has been removed.
- **C2, verified by reading the code and running the spec:** `isRemoved` checks only whether the id is a key of
  `liveKinds`. Decoding happens only in `outputKindOf`, and a `Left` logs a WARN and returns `None`.
  `PanelListUndecodableKindSpec` overrides `liveOutputKinds` to return a bogus kind (`hologram`). The panel then has
  `outputAccess == None` and `outputKind == None`, and the page still answers. A control test with the real repository
  passes. Both tests are green.
- Disclosure to public and share-token callers: `PanelListOutputKindSpec` writes the per-audience key sets as literals
  (owner, creator, viewer grantee, share token, anonymous public, plus creator and share token on A's own panel). They
  are never derived from the response. Each set is its base set plus `outputKind`, with no Output name, pipeline id or
  added owner id. A stranger still gets 404. In the running app, an unauthenticated read of a private dashboard's list
  was 404 and the owner's keys were the base set plus `ownerId` and `outputKind`.
- The binding CONSTRAINTS C1 and C2 are both honoured.

### Phase 2: Code Review — PASS
Gates, run fresh by me in WORKTREE_PATH:
- `npm run lint`: clean. `npm run format:check`: clean. `npm run typecheck`: clean.
- `npm test`:
  - Root jest is the helio-mcp project: 128/128 suites, 1309 tests passed. That includes
    `helio-mcp/src/tools/sharedDashboards.test.ts`, which reads `viewer-panels-response.json`, so executor deviation 5's
    helio-mcp gap is closed.
  - Frontend: 1154/1154 suites, 11789 tests passed. This includes the Home suites after the final `IconThumbnail`
    refactor, which closes executor deviation 6.
- `npm --prefix frontend run build`: succeeded.
- `check:schemas`, `check:scala-quality` (clean) and `check:openspec` (clean): all pass.
- Backend, targeted shards (`nice -n 19 sbt -J-Xmx3g testOnly`), all green:
  - Shard 1, 13 suites / 77 tests: the 3 new specs, `OutputKindDriftSpec`, `SharedDashboardPanelsSeamSpec`,
    `PanelOutputAccessSeamSpec`, `PanelOutputStandingRoutesSpec`, `PublicDashboardRoutesSpec`,
    `PublicRouteOwnerIdLeakSpec`, `PublicRouteOwnerIdLeakApiSpec`, `ShareTokenPublicAccessSpec`,
    `DashboardGranteePanelRoutesSpec` and `PublicLayoutAndFormSchemaRoutesSpec`.
  - Shard 2, `com.helio.api.routes.panels.*` and `com.helio.api.protocols.*`: 54 suites / 605 tests. This covers the
    move from `jsonFormat15` to `jsonFormat16` on every panel write and read route.
  - Not run: a full `sbt testFull` (same gap as executor deviation 5). The change touches one response case class,
    and every route that serialises it was in the shards above.

Code checks:
- Imports and qualifiers: no inline fully qualified names. `org.slf4j.LoggerFactory` is a top-of-file import.
- File lengths: no source file is created past or grown past about 400 lines. The largest touched source file is
  `PanelProtocol.scala`, 372 → 377. `schemas/panels/panel.schema.json` goes from 404 to 409 lines. It was already over
  the limit before this change, and design.md records why it is not a "source file" under CONTRIBUTING's budget. I accept
  that reading (non-blocking, below).
- Types: `knownOutputKind(value: unknown)` narrows server data against `OUTPUT_KINDS`, so there are no casts in
  production code. The `as unknown as Panel` casts are only in test builders.
- Error handling: an undecodable kind logs a WARN and drops only the hint. It never fails the page.
- Tests are meaningful: the executor's recorded mutations a–d are consistent with what I re-ran, and I re-ran d myself
  (above).
- No dead code and no TODOs. The stale `TYPE_ICONS` comment was updated.

### Phase 3: UI Review — PASS
Servers were started with `start-servers.sh` on 7480/10387 against lane DB `helio_hel2048`, `assert-phase servers` passed,
and the servers were stopped afterwards with `stop-servers.sh`.
- `npx playwright test e2e/hel2048-home-output-kind-glyph.spec.ts e2e/hel1578-home-changed-dot.spec.ts --workers=2`:
  9 passed (4 + 5).
- Manual check in the shared Playwright MCP browser, on my port only, with no dialog open: I seeded a dashboard with
  one Output panel of each of the 7 kinds.
  - The panel list returned all 7 `outputKind` values.
  - Home at 1280 light and dark: the glyphs were table, metric (`Hash`), chart and collection (`LayoutGrid`). All are
    16px (`ICON_SIZE.md`) with the existing `home-thumb__icon` colour token (light `rgb(100,94,86)`).
  - `Table`, `Hash` and `LayoutGrid` are clearly different at that size in both themes: a header-and-grid box, a
    hash, and four separate squares.
  - At 390 dark, the table, hash and chart glyphs read clearly.
  - No console errors on Home.
  - Screenshots (lane scratch, not load-bearing beyond this note):
    `/home/matt/Development/helio/.concertino/scratch/HEL-2048/eval-1280-light.png`, `eval-1280-dark.png`,
    `eval-390-dark-page.png`.
  - The seeded user was deleted by exact id with `buildUserDeleteSql`.
- No request was added: the client code adds no fetch, and hel1578's request-budget assertions pass unchanged.

### Overall: PASS

### Non-blocking Suggestions
- `OutputStandingOps.liveOutputKinds` repeats `liveOutputIds`'s SQL. You could write `liveOutputIds` as
  `liveOutputKinds(...).map(_.keySet)` to keep one copy. design.md D2 chose deliberately to leave `liveOutputIds`
  untouched, so this is optional.
- At 390 px the thin story blocks let 16px glyphs spill past their block edges. This is the pre-existing HEL-2030
  sizing, not something this change introduced; it could be raised with the skeptic or as a follow-up.
- `panel.schema.json` is 409 lines. If a reviewer holds that schema files fall under the ~400 budget, use the
  `$ref` split that design.md describes.
- Executor deviations 1, 2 and 4 (no separate red commit, piped output early on, 390 px e2e not captured red on base) are
  process notes with no effect on correctness. The red run is committed as `red-run.txt`.
