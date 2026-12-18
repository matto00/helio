## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD cad3fc26e91f2ab10de97668e14259095c016872. The change dir is untracked, so I read the artifacts from
disk. sha256 of what I reviewed:
- design.md 4e13b9b3...e0b1b
- proposal.md 47c0a5a3...dbd4
- tasks.md 0a5ba2dc...0b6f0

Inputs: ticket.md, proposal.md, design.md, tasks.md, specs/{connector-brands,connector-registry,connector-spi}/spec.md,
skeptic-design-1.md, the driver brief p2181.txt, and the tree. `openspec validate modular-connector-pattern-branded-tiles
--strict` prints "is valid".

### Round-1 change requests, checked against the tree

1. **CR1, sync marker on the run path: addressed.**
   - D7 and tasks 1.5, 1.6 and 5.5 now thread `syncMarker` through `fetchInUnit` and `fetchPooled`.
   - Run-path calls confirmed at EngineSourceLoadOps.scala:105 (`connector.fetchInUnit(...)`) and :123
     (`SqlConnectorDriver.fetchPooled(..., rowsHold = rowsHold)`).
   - `fetchPooled` (SqlConnectorDriver.scala:311-319) already ends in defaulted params, so a trailing default compiles.
     `fetchInUnit` (RestApiConnectorDriver.scala:259) has no overrides in backend/src.
   - SqlDirectCallerInventoryGuardSpec counts call sites per file, not arguments, so passing `syncMarker = None` keeps
     it green.
   - The "Current map" now records the bypass, and 1.7 plans the split for the 397-line file.
2. **CR2, selection keyed on brand id: addressed.** D5a has AddSourceModal hold `brandId` and derive `sourceType`.
   D6 spells out the future path brand → RestApiForm → ConnectorSelectField → create sites.
3. **CR3, format seam: addressed in shape, but D9 names the wrong function (new CR2 below).**
4. **CR4, focus across remounts: addressed.** The picker is mounted once, and tasks 5.6 and 5.9 cover arrowing from
   CSV to Manual to SQL. Hoisting it introduces a new layout defect (new CR1 below).
5. **CR5, risk statement and locator migration: mostly addressed.**
   - The risk text is corrected.
   - I re-ran the locator grep (`git grep` of e2e and frontend tests for the seven labels and the "Source type" role).
     It finds exactly the sites in 5.7.
   - The contrast-guard decision is stated: the exemption stays for SqlTab and UnstructuredSourceForm, which still use
     the class (SqlTab.tsx:97-114, UnstructuredSourceForm.tsx:57-77). The tiles must pass with no exemption.
   - Two gaps remain. The spacing suite's geometry is not migrated (new CR1). Only two of the test files that stub this
     service are listed (new CR3).
6. **CR6, request contract: addressed.** D5a says only `/api/connector-brands` is requested and that `listConnectors`
   and `ConnectorMetadata` are removed. `git grep` confirms SourceTypeToggle.tsx:84 is their only production caller.
   The comment at pipelineServiceAccess.ts:84 is real.
7. **CR7, spec delta: addressed.** The MODIFIED "ConnectorDriver capability metadata" header matches the baseline
   (openspec/specs/connector-spi/spec.md:111) exactly.
8. **CR8, map and D6: addressed.** InlineConnectorSetup and ConnectorSelectField are in the map, and D6 covers all
   three create sites.
9. **CR9, fixture contents and guard label: addressed.** D3 lists each generic brand's authTypes, and the spec scenario
   repeats them. 5.4 is labelled GUARD.

### New findings from the revisions

- **D5a picker above the name field.**
  - AddSourceModal.tsx renders the name field first, then `<SourceTypeToggle>`, in all five branches (lines 152-280).
  - The 16px rhythm comes from `.add-source-modal__stack` and `.add-source-modal__form` (`gap: var(--space-4)`,
    AddSourceModal.css:3-16). A picker hoisted above the branch is a sibling of that stack or form, not a child, so
    nothing in the plan gives it the field gap.
  - The HEL-2034/HEL-2050 rhythm suite measures the current order and will go red:
    - e2e/support/hel2034-add-source-suite.ts:75 measures `nameToType` as type.top minus name.bottom, which becomes
      negative.
    - :76-79 measures `typeToNext`, the type field's `following-sibling::*[1]`.
    - :88-94 measures Ingestion method to the type field.
    - :101 measures dataset "chips to hint", and the name field now sits between them.

  Task 5.7 lists only lines :33 and :64 of that file.
- **D9 step 5 names `RestApiConnectorDriver.toRows`.** `toRows` (RestApiConnectorDriver.scala:151) is a thin wrapper
  that only the preview uses. The run path and the paged path shape rows through `toRowsEither` → `RestRootSelector.rows`
  (:162-163, :205, :269). A Sheets row-shape put in `toRows`, as the README would tell a later ticket to do, would apply
  to previews and not to runs.
- **Test doubles.** The HEL-1600 network guard (frontend/src/test/jest.setup.ts:6, networkGuard.ts) fails any test that
  makes an unmocked request.
  - 12 test files stub `connectorService` today:
    - the five App.* tests through `connectorServiceMock()`;
    - CreatePipelineModal.test.tsx:45;
    - SourcesPage.test.tsx:21;
    - AddSourceModal.pagination.test.tsx:33;
    - AddSourceModal.restApi.test.tsx;
    - AddSourceModal.test.tsx;
    - SourceTypeToggle.test.tsx;
    - both mock factories.
  - Most of these use `...jest.requireActual`, so a new brand function in the same module would make a real request.
  - Task 3.6 names only the two factories, and 5.10 says the existing suites stay "green unchanged". Both cannot hold.

### Verdict: REFUTE

### Change Requests

1. **Plan the layout and the spacing-suite migration for the hoisted picker (D5a, tasks 3.4 and 5.7).**
   - Specify the container: the picker and the active branch sit in one column stack using `var(--space-4)`, either
     with one wrapper or by moving the stack class up a level. The picker then keeps the one-gap rhythm above the name
     field for all seven kinds.
   - Add a task that re-specifies the HEL-2034 rhythm suite for the new order:
     - picker to name = 16;
     - name to the next element = 16;
     - Ingestion method measured from the name field;
     - dataset hint measured from the name field.
     Lines to change: e2e/support/hel2034-add-source-suite.ts:75-79, :85-86, :88-94 and :101. Say in the task that this
     is a deliberate re-specification because the order changed, not a loosened tolerance.
   - The red run must show these assertions failing before the layout is fixed.
2. **Correct the format seam (D9 step 5, README task 2.5).** Name `RestRootSelector.rows`, reached through
   `RestApiConnectorDriver.toRowsEither`, as the point where a brand's row shape is applied. Both the in-unit path
   (RestApiConnectorDriver.scala:269) and the paged path (:205) go through it. Do not name `toRows`, which only the
   preview uses. The README's "how to add a connector" steps must say the same.
3. **Complete the test-double migration (tasks 3.6 and 5.10).**
   - List every file that stubs `connectorService` today, from the 12 above, and give each a stub for the brand request
     under the HEL-1600 pattern. Remove the dead `listConnectors` keys.
   - Name the module the brand service lives in. 3.2 says only "a brand service".
   - Reword 5.10 to "green, with only the stub swap", so it no longer says "unchanged".

### Non-blocking notes

- **Fallback list in production code.** D4 has production code import `shared-test-fixtures/connector-brands/brands.json`
  as the fallback list. No production frontend file imports from `shared-test-fixtures/` today. The existing convention
  is a production constant pinned to the fixture by a test (sqlTlsWarning.ts, actionLabels.ts, referenceMarks.ts).
  Following it keeps a test-fixtures directory out of the app bundle.
- **Stale comment.** connectorEntityService.ts:2 also mentions connectorService's `GET /api/connector-types`. Update it
  with the pipelineServiceAccess.ts:84 comment.
- **Inventory guard during the split (1.7).** If the split moves code that calls
  `SqlConnectorDriver.(execute|fetch|...)` into a new file, SqlDirectCallerInventoryGuardSpec counts it as a new caller,
  because only SqlConnectorDriver.scala is excluded. Keep extracted code free of such calls, or update the inventory on
  purpose.
- **Order change in the PR body.** The picker moving above the name field is a self-approved product call. It is
  reasonable, and it also gives the configure step a new first tab stop. Say so in the PR body.

### Follow-up triage (not filed)

- None.
