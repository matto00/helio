## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `e33fc409631b3922a7b5a42c6a5b2812643b81d0` (red commit 6fd814cca, implementation e33fc4096) against the
live-resolved base `cad3fc26e91f2ab10de97668e14259095c016872`. Every gate below was run by me in the worktree; raw
outputs are in `/home/matt/Development/helio/.concertino/scratch/HEL-2181/eval-1/`.

### Phase 1: Spec Review — PASS
Issues: none blocking.

- AC1 (layers explicit and documented): `ConnectorTransport` is required on `ConnectorMetadata`. The README now has the
  layer map, transport-to-files table, where auth lives, the two read paths, the format seam, the sync marker, and
  "how to add a connector" (brand only, new kind, new transport). PASS.
- AC2 (declarative brand, plain icons, no third-party logo): `ConnectorBrand`, `BrandIcon`, `LogoUsage` and
  `ConnectorBrandRegistry` hold 7 generic brands. `violations` enforces unique ids, an existing kind with the same
  transport, `Logo` requiring `Checked`, and at least one auth type. No logo assets ship. PASS.
- AC3 (tiles): the shared `TileRadioGroup` and `SourceBrandPicker` are mounted once above the name field, as the
  approved design (D5a) says. Verified live (Phase 3). PASS.
- AC4 (sync-marker seam): optional and ignored on SPI `fetch`, `fetchInUnit` and `fetchPooled`. The engine passes
  `syncMarker = None` explicitly. PASS.
- AC5 (OAuth slot): `ConnectorAuthType.OAuth2` with `implemented = false`. PASS.
- AC6 (no behaviour change): `ConnectorAuthShape` and the create paths are untouched. The only wire change to
  connector-types is the additive `transport`; `ConnectorRegistrySpec` pins the other fields to their pre-change
  values. Moving the SQL refusal exceptions into `SqlRefusalExceptions.scala` is a verbatim move in the same package.
  The full backend suite is green. PASS.
- AC7 (Google Sheets worked, not built): this is in the README "Worked example" and design D9. PASS.
- AC8 (agent surface): helio-mcp `types.ts` and the `list_connector_types` description gained `transport`, with a test.
  The api-contract skill documents both routes. Nothing was deployed. PASS.
- Tasks: every box is ticked and matches the diff. No scope creep was found.
- CONSTRAINTS C0 (red first, raw red committed before implementation): honoured. 6fd814cca carries only tests,
  openspec files and evidence. The evidence files are raw runner output: sbt compile errors and a `testSelected`
  failure list, jest FAIL blocks with stack frames, a Playwright JSON reporter dump, and line-mode output carrying
  `M|...` measurement lines. None of it is a retyped summary.

### Phase 2: Code Review — FAIL
Gates (fresh runs, my own):
- `npm run lint`: exit 1, with 24 errors, all in gitignored `scripts/concertino/**/*.cjs` (CON-313, not this diff).
  `npx eslint --max-warnings=0 <every changed .ts/.tsx/.cjs/.js>`: exit 0.
- Every other pre-commit step, run one at a time (`check:repo-integrity`, `typecheck`, `check:e2e-types`,
  `check:helio-mcp-types`, `format:check`, `check:schemas`, `check:spec-structure`, `check:openspec`(+selftest), and
  every `check:*` and selftest through `check:e2e-shard:selftest`): all exit 0.
- `npm test`: exit 0. Root jest: 135 suites, 1384 tests. Frontend: 1336 suites, 13409 tests. This includes
  `helio-mcp/src/tools/read.connectorTypes.test.ts`.
- `npm --prefix frontend run build`: exit 0.
- `sbt testFull`, run as 8 shards (`HELIO_TEST_SHARD_INDEX=0..7`, `nice -n 19 sbt -J-Xmx3g`, lane DATABASE_URL): every
  shard exited 0 with 0 failures (1207 + 1528 + 1624 + 2232 + 1974 + 1592 + 1727 + 1702 succeeded). The new and changed
  specs ran: ConnectorBrandRegistrySpec, SyncMarkerRunPathSpec, ConnectorRegistrySpec (shard 7), ConnectorRoutesSpec
  (shard 1), ConnectorAuthTypeSpec (shard 6).

Executor claims, verified:
- Both commits used `-n`, and both commit messages say so and why (CON-185). The disclosure is accurate: the hook fails
  only on CON-313 files, and every other step passes. Nothing undisclosed.
- The two jest files edited by a throwaway node script (AddSourceModal.test.tsx and AddSourceModal.restApi.test.tsx):
  the diff only swaps `getByRole("button", …)` for `getByRole("radio", …)` on source-type locators and rewrites the
  header comment. Correct, and nothing else changed.
- Guards that cannot go red, as disclosed: the `/api/connector-brands` 401 row and the `ConnectorAuthShape` read-back.
  The engine-load None guard covers REST only, because `SqlConnectorDriver` is an object. Accepted as guards; see the
  suggestions.
- File length: no file this PR creates or grows is past about 400 lines. RestApiConnectorDriver.scala went from 383 to
  392, api/package.scala from 388 to 390, and AddSourceModal.tsx is under 380. DESIGN.md is documentation and grew by 3.
- `/api/dashboards` paths were not touched. No migration.

Issues:
1. **Stale comments this PR made false (readability; CONTRIBUTING "Comments")**. The diff swaps the `listConnectors`
   stub for `listConnectorBrands` in `AppMockFactories.connectorServiceMock()`, CreatePipelineModal.test.tsx and
   SourcesPage.test.tsx. Seven comments above those mocks still say the mock "stands in for GET /api/connector-types,
   which these tests reach (AddSourceModal)". After this change the module issues `GET /api/connector-brands`, and the
   app never requests connector-types (proven by `connectorService.test.ts` and the new e2e). The sites:
   - `frontend/src/app/App.navigation.test.tsx:32`
   - `frontend/src/app/App.phoneSheet.test.tsx:43`
   - `frontend/src/app/App.shellCreate.test.tsx:32`
   - `frontend/src/app/App.strictMode.test.tsx:36`
   - `frontend/src/app/App.test.tsx:38`
   - `frontend/src/features/pipelines/ui/CreatePipelineModal.test.tsx:43`, directly above lines this PR edited
   - `frontend/src/features/sources/ui/SourcesPage.test.tsx:19`, directly above lines this PR edited

   The PR updated the equivalent comments in `pipelineServiceAccess.ts` and `connectorEntityService.ts` (task 3.5) and in
   the two AddSourceModal tests, so these seven were missed, not left on purpose.

Otherwise clean:
- DRY: the stub factory now uses a `brand()` helper.
- Types: the one `as SourceType` cast is commented and backed by the kind/transport invariant test.
- No dead code: `SourceTypeToggle` is deleted. The `add-source-modal__type-btn` CSS stays used by SqlTab and
  UnstructuredSourceForm, as the design says.
- Hover is gated with `@media (hover: hover)`, the focus ring uses `var(--app-focus-ring)` with a 2px offset, and
  colours and spacing are tokens. `check:tokens` is green.

### Phase 3: UI Review — PASS
Run against the lane app. Servers were started with `start-servers.sh` and
`DATABASE_URL=jdbc:postgresql://localhost:5432/helio_hel2181?user=$USER` exported in the same command. I confirmed the
backend wrote to `helio_hel2181`: the source I created exists there, and the test user is absent from `helio`.

The shared Playwright MCP browser was parked on another lane's port (`localhost:7617/login`), so I did not navigate it.
I drove my own headless Chromium instead (`ui-review.cjs`, `ui-review-2.cjs` in scratch). Two throwaway users were
registered and then deleted by exact id with `buildUserDeleteSql`. A third, from a run that crashed on a script bug,
was deleted the same way. 0 rows remain. Servers were stopped with `stop-servers.sh` (`STOPPED ports=7613,10520`).

- Happy path: I chose the Manual tile, typed a name and a field, clicked "Next: Add rows", then "Create source". The
  modal closed, and a `dataset` row "HEL-2181 eval manual" was created in the lane DB.
- Brand route: `GET /api/connector-brands` answers 200 with the 7 brands (no `logoUsage`), or 401 with no session.
  `GET /api/connector-types` carries `transport` on every entry. The app requested `/api/connector-brands` and
  `/api/connectors` (the stored-connector list, which existed before this change), never `/api/connector-types`.
- Unhappy path: with `/api/connector-brands` forced to 500, the 7 fallback tiles render in order and the SQL tile
  still opens the SQL form. The only console output was the forced 500's resource-load line; there was no app
  exception.
- Console: no app errors in any flow. The 401 from `/api/auth/me` before login is expected. My first script run also
  logged 429s, because my own script spent its user's 120/60 s budget reloading `/sources` eight times. That is a test
  artifact, not an app defect; part 2 used a fresh user.
- Keyboard and screen reader:
  - The ARIA tree is `radiogroup "Source type"` holding 7 `radio`s, with "REST API" `[checked]`, followed by
    `textbox "Source name"`.
  - Tab order is Close, then the checked tile, then Source name (roving tabindex).
  - Arrow keys move, select and focus, with wrap-around. Going CSV, Manual, SQL, Text, PDF, Image, REST and back shows
    the matching form each time, and focus stays on the checked tile.
  - Space selects. Tab out of the group lands on that kind's name field.
- Breakpoints 1440, 1100, 768 and 390, both themes: no horizontal overflow on the document, the dialog or the body
  (all 0). At 390 the tiles wrap two per row at 151x72. At 1440 they are four per row at 119x72.
  - Checked tile, light: border `rgb(249,115,22)` (accent), with an accent-dim wash.
  - Checked tile, dark: accent border, with the wash at 0.1.
  - Unchecked border, light: `rgba(33,29,25,.11)`. Dark: `rgba(242,239,233,.09)`.
- Persisted evidence (refs):
  - `/home/matt/Development/helio/.concertino/runs/HEL-2181/evidence/.concertino/scratch/HEL-2181/eval-1/shots/modal-light-1440.png`
  - `…/eval-1/shots/modal-dark-1440.png`
  - `…/eval-1/shots/modal-dark-390.png`
  - `…/eval-1/shots/modal-light-390.png`
  - `…/eval-1/shots/focus-ring-light.png`
  - `…/eval-1/ui-review.txt`
  - `…/eval-1/ui-review-2.txt`

  Every claim above rests on measured values in the two `.txt` files, not on file timestamps.
- Visual cohesion and design-language judgment are left to the skeptic. The tiles follow the card-radiogroup look (a
  hairline that turns to an accent border plus a dim wash) and read cleanly in both themes.

### Overall: FAIL

### Change Requests
1. Update the seven stale HEL-1600 comments so they name the request the mock now stands in for, `GET
   /api/connector-brands` (the brand list the Add source picker loads). Change the comment text only; no code change.
   - `frontend/src/app/App.navigation.test.tsx:32`
   - `frontend/src/app/App.phoneSheet.test.tsx:43`
   - `frontend/src/app/App.shellCreate.test.tsx:32`
   - `frontend/src/app/App.strictMode.test.tsx:36`
   - `frontend/src/app/App.test.tsx:38`
   - `frontend/src/features/pipelines/ui/CreatePipelineModal.test.tsx:43`
   - `frontend/src/features/sources/ui/SourcesPage.test.tsx:19`

   Afterwards, a `git grep -n "connector-types" -- frontend/src` should show only `connectorService.ts:4`, the
   `AddSourceModal.tsx` narrowing comment and `connectorService.test.ts`.

### Non-blocking Suggestions
- `openspec/changes/modular-connector-pattern-branded-tiles/specs/connector-registry/spec.md`: the MODIFIED requirement
  keeps the title "SourceTypeToggle renders from the registry", but that component is deleted. Consider a RENAMED entry
  (for example "Source-type picker renders from the brand registry") so the archived spec does not name dead code.
- `useConnectorBrands` and `AddSourceModal`: if a server list ever omits the selected `brandId`, `sourceType` falls back
  to `rest_api` but no tile is checked, so no tile has `tabIndex=0` and Tab skips the group. This cannot happen with
  today's brands. A later brand ticket could reset `brandId` to the first brand when it is absent.
- `SyncMarkerRunPathSpec` "pass no sync marker to the REST read" is a guard, as disclosed: omitting the argument would
  also give `None`. It only catches a future `Some(...)`. The SQL engine call has no equivalent guard. This is fine as
  documented; HEL-606 will need a real red test when it starts passing a marker.
- `TileRadioGroup.css` uses literal `minmax(112px, 1fr)` and `min-height: 72px`. These are not spacing, type or colour
  tokens, and `check:tokens` passes. Whether the card height should match an existing card radiogroup is the skeptic's
  call.
