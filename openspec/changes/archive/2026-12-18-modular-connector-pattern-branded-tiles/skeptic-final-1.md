## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `de2aeeadd79a867b9924669187257ab297850e0b`. The diff base was resolved live with `resolve-review-base.sh` (exit 0): `cad3fc26e91f2ab10de97668e14259095c016872`, 91 files. The spawn-cwd guard printed READY. I read the binding lane constraints and the driver brief p2181.txt before starting.

### What I verified (with evidence)

**AC1, the layers in code and in the README: met.**
- `ConnectorTransport` (`http`, `sql`, `file`, `manual`) is now a required field on `ConnectorMetadata`, and every registry entry sets it.
- The README is rewritten. It covers the three-layer map, a table of each transport's files, where auth lives, the two read paths, the format seam (`RestRootSelector.rows`), the sync marker, and "How to add a connector" in three cases: a brand only, a new kind, and a new transport.
- It also covers the brand-aware create sites that are not built yet, and warns about `config.brand` and `ConnectorAuthShape.encode`.
- Judgment: a later ticket can actually follow it. The steps name exact files, and they include the fixture and the fallback list that must move together.

**AC2, a declarative brand entry: met.**
- `ConnectorBrand` has `id`, `displayName`, `kind`, `transport`, `authTypes`, `icon`, `defaultBaseUrl` and `logoUsage`.
- `LogoUsage.Checked` records the guidelines URL, the date checked and notes.
- `ConnectorBrandRegistry` ships 7 generic brands. Each has `BrandIcon.Generic` and `NoThirdPartyMark`.
- `violations` rejects a `Logo` that has no `Checked` record. The mutation evidence shows this test goes red.
- No third-party asset ships: there is no `assets/connector-logos/` directory in the diff.

**AC3, the tiles follow DESIGN.md: met on visual judgment.**
- I used my own headless Chromium against 7613. The shared MCP browser was on another lane's port (7617) with no dialog open, and I did not navigate it.
- `TileRadioGroup.css` matches the sibling `.canvas-swatch` and the Appearance type cards property for property:
  - `--app-border-subtle` hairline and `--app-radius-lg`
  - `--app-accent` border with an `--app-accent-dim` wash when selected
  - `--app-border-strong` on hover, behind `(hover: hover)`
  - `--app-focus-ring` with a 2px offset
  - `--space-2` gaps and `--text-sm`
- The only literal values are 112px (minimum column) and 72px (minimum height). Canvas swatches use a literal 56px the same way, so this matches house practice.
- Screenshots:
  - 1280 light (REST checked): `/home/matt/Development/helio/.concertino/runs/HEL-2181/evidence/.concertino/scratch/HEL-2181/skeptic-shots/1280-light-rest.png`
  - 1280 dark (SQL checked and focused by arrow keys): `.../skeptic-shots/1280-dark-sql-focus.png`
  - 390 light: `.../skeptic-shots/390-light-rest.png`
  - 390 dark: `.../skeptic-shots/390-dark-sql-focus.png`
  - Sibling for comparison, Settings > Appearance: `.../skeptic-shots/1280-light-settings-canvas-sibling.png`
- In both themes the tiles read as the same family as the type-style and canvas cards.
- Measured layout and focus:
  - 1280px: tiles are 119x72 in rows of 4 and 3.
  - 390px: tiles are 151x72 in 2 columns, 4 rows.
  - Document and dialog horizontal overflow is 0 in all four captures.
  - 0 console errors.
  - Initial focus is the dialog title, as before.
  - Arrow keys move both focus and the checked state. The focus ring shows in dark mode.
- Network: the modal requested `/api/connector-brands` and never `/api/connector-types`. The other request it made, `/api/connectors`, is the REST form's existing connector list.

**AC4, the sync-marker seam: met.**
- `SyncMarker` is `Since(Instant)` or `Cursor(String)`.
- It is a trailing parameter with default `None` on SPI `fetch`, `fetchInUnit`, `fetchPooled`, and the SQL SPI override.
- `EngineSourceLoadOps` passes `syncMarker = None` explicitly at both call sites.
- No implementation reads it: the REST and SQL parameters are `@unused`.
- The committed mutation evidence (`evidence/mutation-backend-sbt.txt`) shows all three `SyncMarkerRunPathSpec` tests going red when the marker is honoured.

**AC5, an OAuth slot: met.** `ConnectorAuthType.OAuth2` has `implemented = false`. No create path or `ConnectorAuthShape` code changed (both are absent from the diff).

**AC6, no behaviour change for REST/SQL reads or stored rows: met.**
- The backend read-path diff only adds a parameter that is never read.
- `SqlConnectorDriver`'s three exception classes moved verbatim to `SqlRefusalExceptions.scala`, in the same package.
- There is no migration and no stored-shape change.
- The stored-row read-back is labelled `// GUARD, not a red test` in `ConnectorAuthTypeSpec`.
- I re-ran, fresh: `nice -n 19 sbt -J-Xmx3g "testOnly ConnectorBrandRegistrySpec ConnectorAuthTypeSpec ConnectorRoutesSpec ConnectorRegistrySpec SyncMarkerRunPathSpec ConnectorSpec"`. Result: 6 suites, 42 succeeded, 0 failed, exit 0 (output in `.concertino/scratch/HEL-2181/skeptic-sbt.txt`).
- I did not re-run the full backend suite. Backend files have not changed since the evaluator's 8-shard green run on e33fc4096.

**AC7, Google Sheets worked through and not built: met.**
- The README and design D9 cover the brand entry, the SVG plus one line in `brandIcons`, the brand-aware create path, OAuth (HEL-595), and the `values` row-shape option in `RestRootSelector.rows`.
- No Sheets, BigQuery, Snowflake, S3 or GCS code is in the diff.

**AC8, the agent surface: met.**
- `list_connector_types` has the new description, `types.ts` adds `transport`, and the helio-api-contract skill has entries for both routes.
- `schemas/sources/connector-brand-response.schema.json` and the shared fixture are added. `ConnectorRoutesSpec` checks the route's output equals the fixture, and the frontend `connectorBrands.test.ts` pins the fallback list to the same fixture.
- I ran `npx jest helio-mcp/src/tools/read.connectorTypes` from the worktree root: 2 passed. My first attempt ran from `helio-mcp/` with the wrong jest config and failed to parse. That was my measurement error, and it was corrected by running from the root.
- Frontend: after `npm ci`, `npx jest --maxWorkers=3` on TileRadioGroup, SourceBrandPicker, connectorBrands, AddSourceModal, connectorService, CreatePipelineModal and SourcesPage gave 11 suites, 90 tests, all passed.

**Picker-first order (judgment): accepted.** Choosing the source, then naming it, matches how comparable apps order this. It also removes the per-branch remount that dropped focus. The e2e rhythm suite was updated to measure type→name and name→next. The phone cost is real but acceptable: at 390px the picker takes about 330px before the name field.

**Proof versus guard labelling.**
- Correctly labelled as guards: the `ConnectorAuthShape` read-back and the engine-load "passes None" check (disclosed in tasks 5.4 and 5.5 and in evaluation-1).
- Mutation and red evidence exist for the fixture pin, the order and labels, the arrow keys and focus, the unknown-icon fallback, the logo-usage rule, the sync-marker equality tests, and the fallback tab stop.
- **One gap, below.**

**Mutation finding (reproduced twice, self-authenticating).**
- In a detached scratch worktree at HEAD, I replaced `AddSourceModal.tsx:54` (`const sourceType = (brands.find((b) => b.id === brandId)?.kind ?? "rest_api") as SourceType;`) with `const sourceType = brandId as SourceType;`.
- All AddSourceModal and SourceBrandPicker suites still pass: 5 suites, 40 tests.
- The diff and the verbatim jest output are in `/home/matt/Development/helio/.concertino/runs/HEL-2181/evidence/.concertino/scratch/HEL-2181/skeptic-mutation-brand-kind.txt`.
- So nothing proves the brand-to-kind mapping, which is the one line that makes a brand a thin layer over a kind. The spec requires it: "The selection SHALL be a brand id; the source kind (and so the form shown) SHALL be the selected brand's kind".
- Every test uses the shipped brands, where id equals kind, so the mapping is never exercised.
- Under the mutation, the README's own worked example breaks silently. A `google_sheets` brand (kind `rest_api`) would fall through the branch chain to the CSV form.

### Verdict: REFUTE

### Change Requests
1. **Add a red-first test proving the selected brand's `kind`, not its `id`, picks the form.**
   - In `frontend/src/features/sources/ui/AddSourceModal.brands.test.tsx`, have the mocked `listConnectorBrands` resolve a list that includes a brand whose id differs from its kind, for example `{id: "acme_api", displayName: "Acme", kind: "rest_api", transport: "http", ...}`.
   - Choose the "Acme" tile and assert that the REST form shows (for example, the Connector field or the endpoint-path input), not the CSV form.
   - Then mutate `AddSourceModal.tsx:54` to `const sourceType = brandId as SourceType` and record the red run as evidence: the new test must fail.
   - No production code change is expected. This is a narrow, no-behaviour-change round.

### Non-blocking notes
- The `connector-registry` spec delta's MODIFIED requirement is still titled "SourceTypeToggle renders from the registry". The archived spec will name a deleted component. A RENAMED entry would fix that (also raised by the evaluator).
- At 390px, 7 tiles in 2 columns push the name field to about y=480 on an 844px screen. Acceptable today. Once branded brands arrive, a compact phone variant (3 columns, or a smaller minimum height) is worth considering.
- `helio-mcp` `list_connector_types` still lists `static` among the kinds in its description. That wording predates this change and is not caused by this diff.
- Cleanup:
  - My throwaway user `a6d09504-9e16-4aef-ba73-911ca173409d` was deleted from `helio_hel2181` by exact id with `buildUserDeleteSql`; a check afterwards found 0 rows.
  - Servers were stopped with `stop-servers.sh` (`STOPPED ports=7613,10520`).
  - The scratch mutation worktree was removed with `git worktree remove`.
