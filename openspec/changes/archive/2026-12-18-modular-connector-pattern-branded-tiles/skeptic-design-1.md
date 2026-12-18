## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD cad3fc26e91f2ab10de97668e14259095c016872 (the change dir is untracked; artifacts read from disk).
Inputs read: ticket.md, proposal.md, design.md, tasks.md, specs/{connector-brands,connector-registry,connector-spi}/spec.md,
the Linear ticket HEL-2181 (description matches ticket.md), the driver brief p2181.txt, and the tree.

### What I verified (with evidence)

- **Map, backend file list**: `git ls-files backend/src/main/scala/com/helio/domain/connectors/`. Every file named in
  "Current map" exists. ConnectorAuthShape keys (`authType` none|bearer|api_key, `apiKeyName`, `apiKeyPlacement`,
  `defaultHeaders`, `implicit`) are confirmed at ConnectorAuthShape.scala:16-20 and 47-61. `connector_credentials` is
  V92. `DataSourceKind.parseKind` is DataSource.scala:294. The highest migration is V162. Registry order and authKind
  strings (`configurable`, `basic`, `none`) are confirmed in ConnectorRegistry.scala, RestApiConnectorDriver.scala:24-35
  and SqlConnectorDriver.scala:38-50.
- **Map, what it gets wrong or leaves out**:
  - Production runs never call `ConnectorDriver.fetch`. EngineSourceLoadOps.scala:105 calls
    `RestApiConnectorDriver.fetchInUnit`, and EngineSourceLoadOps.scala:123 calls `SqlConnectorDriver.fetchPooled`.
    `git grep` finds no main-code caller of the SPI `fetch(config, maxRows, ...)`. RestApiConnectorDriver.scala:249-256
    only forwards to `fetchInUnit`.
  - Format and flattening are not where the layer model says they are. REST root selection and `toRows` live in
    `domain/connectors` (RestRootSelector, RestResponseReads). Flattening is `JsonFlattener.detectMapPaths` plus
    `PipelineRowJson.jsRowToRow` in the engine (EngineSourceLoadOps.scala:117-118 and 127-128). The map does not say
    either of these.
  - Two of the files the brief named are missing from the map. `InlineConnectorSetup.tsx:86` also hardcodes
    `kind: "rest_api"`, which makes it a third create site. `forms/ConnectorSelectField.tsx:14` embeds
    `CreateConnectorModal` inside the Add Source REST form.
- **Picker placement (D6)**: `SourceTypeToggle` is the only place a user picks where data comes from. The Connectors
  page "New connector" opens a REST-only credential form with no choice, and the REST source form reaches the same
  modal through ConnectorSelectField. Putting the tiles on the Add Source "Source type" picker is a faithful reading of
  "the connector picker".
- **SourceTypeToggle mounting**: AddSourceModal.tsx renders `<SourceTypeToggle>` in 5 separate branches (lines 170,
  195, 219, 243 and 272). The dataset, text, pdf and image branches sit under `div.add-source-modal__stack`. The REST,
  CSV and SQL branches sit under `<form id="add-source-configure-form">`. Changing type across that boundary (CSV to
  Manual, Manual to SQL, SQL to Text) therefore unmounts and remounts the toggle. That re-runs its fetch effect and
  removes the focused element.
- **Role change versus tests**: with role="radio" (D5), these existing locators that find the source-type control by
  `getByRole("button")` or `getByRole("group")` stop matching:
  - e2e/hel1079-dataset-management-ui-live.spec.ts:51
  - e2e/hel910-pipeline-to-dashboard-flow.spec.ts:116
  - e2e/hel968-multi-root-editor-flow.spec.ts:42 and :67
  - e2e/hel2034-button-groups.spec.ts:87
  - e2e/support/hel2034-add-source-suite.ts:33 (the group locator) and :64 (the type click)
  - e2e/hel2010-source-warning-spacing.spec.ts:311
  - frontend SourceTypeToggle.test.tsx, 4 sites

  The hover-contrast exemption at e2e/support/state-surface-contrast-guard/finish.ts:75 is keyed on the class
  `[add-source-modal__type-btn]`.
- **Requests**: `listConnectors` (`/api/connector-types`) has exactly one production caller, SourceTypeToggle.tsx:84.
  Test doubles mock it in AppMockFactories.tsx:42 and AddSourceModalMockFactories.tsx:39. The brief records the
  HEL-1774 modal request budget at 91-92 requests against a limit of 90 (HEL-2159).
- **Spec baselines**: openspec/specs/connector-spi/spec.md:111 ("ConnectorDriver capability metadata") lists every
  `ConnectorMetadata` field. The delta adds `transport` to the type but does not modify this requirement. The MODIFIED
  headers in connector-registry ("SourceTypeToggle renders from the registry", "GET /api/connector-types returns the
  registry", "list_connector_types MCP tool") match the baseline exactly.
- **File lengths**: SqlConnectorDriver.scala is 397 lines and RestApiConnectorDriver.scala is 383.
- **Existing tile radiogroups**: CanvasStylePicker.tsx:41, DashboardBackgroundKindPicker.tsx:69 and
  AppearanceSection.tsx:60 are already radiogroups of cards. A comment at DashboardAppearanceEditor.css:179 describes
  their shared visual: hairline border, then accent border and wash when selected.
- **Scala overload check**: RestApiConnectorDriver has two `fetch` overloads. The 2-arg one at line 128 declares no
  default arguments, so adding a defaulted trailing parameter to the SPI overload compiles.
- **Placeholders**: the design has no TODO or TBD. D9 step (4) is the one piece of hand-waving (see CR3).

### Answers to the orchestrator's questions

1. **Shape and intent.** The transport, brand and registry pieces are the right shape. D6 (tiles on the Add Source
   picker, not the Add Connector modal) is a faithful reading. Two parts do not yet deliver the owner's layers:
   - The sync-marker seam is not on the path runs take (CR1).
   - "Sources own format and flattening" has no seam, and the brand-to-kind selection model cannot hold a second brand
     on the same kind (CR2, CR3).
2. **Split.** No. A backend-only first PR would ship `/api/connector-brands` with no consumer, and the tiles cannot
   exist without the brand registry. Once the revisions below are in, the size is still one ticket.
3. **"No behaviour change" provable.**
   - Stored rows: yes. ConnectorAuthShape and the stored shape are untouched, and 5.4 is a guard (CR9).
   - connector-types fields: yes, via 5.2.
   - REST and SQL unchanged: only partly. 5.5 exercises the SPI `fetch` that no run calls (CR1).
   - Add Source UI: not as written. The risk section claims the tiles "keep role and accessible names". That is false
     under D5 (CR5). Arrow-key selection also loses focus across branches (CR4).
4. **Map correctness.** Mostly correct. It misses the engine bypass of SPI `fetch`, where flattening lives, and two
   frontend create and embed sites (CR1, CR3, CR8).

### Verdict: REFUTE

### Change Requests

1. **Put the sync-marker seam on the run path (D7, connector-spi delta, tasks 1.5 and 5.5).** Runs read through
   `EngineSourceLoadOps` → `RestApiConnectorDriver.fetchInUnit` and `SqlConnectorDriver.fetchPooled`, never through
   `ConnectorDriver.fetch`. A marker added only to the SPI method means HEL-606 still has to change the real signatures,
   so the AC4 seam does not exist.
   - Thread `syncMarker: Option[SyncMarker] = None` through `fetchInUnit` and `fetchPooled`, and through the
     `EngineSourceLoadOps` load call. Keep it on the SPI `fetch` too, for consistency.
   - Rewrite 5.5 so the identical-request and identical-query guards run through `fetchInUnit` and `fetchPooled`.
   - Add the engine bypass to "Current map".
   - Plan the split of SqlConnectorDriver.scala (397 lines) if it goes past ~400 (Fix-in-PR rule).
2. **Key the picker on brand id, not kind (D5, D9, connector-brands spec).** `SourceTypeToggle` keeps
   `active: SourceType` and `onChange(kind)`. With D9's `google_sheets` brand (kind `rest_api`), the REST API tile and
   the Google Sheets tile would both be checked. That breaks the spec's "exactly one tile is exposed as checked", and a
   brand could never reach the REST form.
   - Specify that AddSourceModal holds the selected brand id and derives the kind from it.
   - Specify how the selected brand reaches the REST form: `defaultBaseUrl`, the allowed auth types, and filtering
     ConnectorSelectField's connectors.
   - Update D9's steps to say this is part of the pattern. Without it, "adding a SaaS connector is mostly config" is
     not true.
3. **Name the format and flattening seam (D9 step 4, README task 2.5).** "A source-side flattener for the `values` grid
   in sources" names no type, file or hook. Today root selection is in `domain/connectors` and flattening is in the
   engine. The design must:
   - state where format and flattening live today;
   - state where a brand-specific response shaper plugs in. That can be a declared seam, such as a brand-level default
     `rootSelector` or a named row-shaper keyed by brand, or an explicit statement that Sheets needs a code change at a
     named file;
   - have the README "how to add a connector" steps say the same.

   This is the "sources own format, flattening and sync markers" layer the owner asked for. AC1 requires it to be
   explicit.
4. **Keep focus across tile changes (D5, connector-brands "Keyboard selection" scenario).** AddSourceModal remounts
   `SourceTypeToggle` when the type crosses the div/form branch boundary (AddSourceModal.tsx:170-272). Arrow keys
   select on move, so pressing ArrowRight from CSV to Manual, Manual to SQL, or SQL to Text would drop focus to the
   body.
   - Hoist the picker so it is mounted once above the branch switch. Restoring focus after a remount also works, but
     hoisting is preferred.
   - Add a jest and e2e case that arrows across one of those boundaries and asserts the newly checked tile has focus.
   - Hoisting also stops the brand fetch from repeating on every type change.
5. **Correct the risk statement and plan the test migration (design Risks, tasks).** "Tiles keep role and accessible
   names" is false: role="radio" replaces role="button", and the group becomes a radiogroup. Add a task that updates
   every locator listed under "What I verified": the e2e specs, the hel2034 support suite and the SourceTypeToggle
   jest tests. That task must also decide the state-surface-contrast-guard exemption keyed on
   `[add-source-modal__type-btn]` (finish.ts:75): either give the tiles a hover that passes the guard, or re-key the
   exemption with a stated reason. Also add the new brand service to the test doubles (AppMockFactories.tsx,
   AddSourceModalMockFactories.tsx).
6. **State the request contract (D4, D5, task 3.4).** Say explicitly that SourceTypeToggle calls only
   `GET /api/connector-brands` and no longer calls `/api/connector-types`. That keeps the per-open request count
   unchanged, and the HEL-1774 modal budget already sits at 91 against 90. Also say what happens to `listConnectors`
   and the frontend `ConnectorMetadata` type once their only caller is gone: keep them with a reason, or delete them.
   "Where it is kept" in 3.4 is ambiguous.
7. **Add the missing spec delta.** Add a MODIFIED requirement for connector-spi "ConnectorDriver capability metadata"
   (baseline spec.md:111) that lists `transport` among the `ConnectorMetadata` fields. Without it, the archived spec
   contradicts the code.
8. **Complete the map and D6's future step.** Add `InlineConnectorSetup` (a third create site that hardcodes
   `kind: "rest_api"`) and `ConnectorSelectField` (it embeds CreateConnectorModal in the Add Source REST form). Change
   D6's "when a second HTTP brand ships" step so it covers all three sites, not only CreateConnectorModal.
9. **Pin the fixture contents and label the guard (D3, task 5.4).** The route is byte-compared against
   `brands.json`, so D3 must list each generic brand's `authTypes`, for example `rest_api` = none, bearer, api_key;
   `sql` = basic; file kinds and `dataset` = none. Otherwise the executor picks them. Label 5.4 as a guard (it cannot
   go red, because ConnectorAuthShape is untouched) rather than red-first evidence.

### Non-blocking notes

- Base `TileRadioGroup`'s look on the existing card radiogroups (CanvasStylePicker, the dashboard texture swatches,
  Appearance type-cards), not on SegmentedRadioGroup's segmented look. Say whether those three move onto it later; that
  can be a follow-up.
- A `basic` auth type in one vocabulary covers SQL user/password, while REST's header auth lives in ConnectorAuthShape.
  That is acceptable, but the README should say that `basic` currently means SQL credentials.
- The visual cohesion check (D5) should include the REST form below the tiles at 390px, since the tile grid makes the
  modal taller.

### Follow-up triage (not filed)

- None raised. Moving the three existing card radiogroups onto `TileRadioGroup` would be MINOR polish, and only if the
  executor does not do it here.
