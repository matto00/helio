## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD cad3fc26e91f2ab10de97668e14259095c016872. The change dir is untracked, so I read the artifacts from
disk. These are the sha256 values of the files I reviewed:
- design.md 3aba64a2...318b9
- proposal.md 47c0a5a3...dbd4 (unchanged since round 2)
- tasks.md 1fc5c165...087a
- specs/connector-brands 96cc8302...e337e63, connector-registry c7899f43...b6d, connector-spi 932552e1...a2c52436a06

### What I verified (with evidence)

**Round-2 CR1, layout of the hoisted picker and the HEL-2034 suite: addressed.**
- AddSourceModal.css:3-16: `.add-source-modal__form` and `.add-source-modal__stack` are both flex columns with
  `gap: var(--space-4)`.
- D5a and task 3.4 now render one `.add-source-modal__stack` that holds the picker field and then the branch element.
- AddSourceModal.tsx:154-287: in every branch the name field is the first child of the branch's stack or form.
  - For REST/CSV/SQL, the picker → name gap is the outer stack's 16px. The name field sits at the top of the form.
  - For dataset/text/PDF/image, the same holds with a nested stack.
- StaticSourceForm.tsx:164-165: the dataset hint is the first child of its form. So "element above the hint" in the
  new layout is the name field, at the same 16px gap. The re-specified measurement can be met.
- Task 5.7a covers hel2034-add-source-suite.ts:75-79, :88-94 and :101. :85-86 are the `near` calls on the :75-79
  values, so they are covered too.
- 5.7a keeps the same `FIELD_GAP`/`LABEL_GAP` tolerances and calls the change a deliberate re-specification.
- The red-first requirement is carried by C0.

**Round-2 CR2, format seam: addressed.**
- RestApiConnectorDriver.scala:162-163: `toRowsEither` delegates to `RestRootSelector.rows`
  (RestRootSelector.scala:11).
- Run path in unit: :268. Paged path: :311, as the function passed to `fetchPaged`/RestPagedFetch. Infer: :205,
  :368. Preview: SourceRefreshPreviewOps.scala:96, through `toRowsEither`.
- D9 step 5 and task 2.5 now name `RestRootSelector.rows` as the row-shape seam.

**Round-2 CR3, test doubles: addressed.**
- `git grep -l -E 'connectorService|listConnectors' -- frontend/src e2e` lists these test files:
  - the five App.* tests plus AppMockFactories;
  - CreatePipelineModal.test;
  - SourcesPage.test;
  - AddSourceModal.{pagination,restApi,test};
  - SourceTypeToggle.test;
  - AddSourceModalMockFactories.
- That is exactly the D5a / task 3.6 list. The module is named: `frontend/src/features/sources/services/connectorService.ts`.
- 5.10 now reads "green, with only the stub swap (3.6) and the locator/order updates (5.7, 5.7a) changed".

**Round-2 non-blocking note on the fixture in production code: taken.** D4 now uses a production constant
`FALLBACK_CONNECTOR_BRANDS` that a jest test pins to the fixture.

**Locator inventory re-checked.** I ran a `git grep` of e2e for `getByRole("button"` with the seven labels. It finds
exactly:
- hel1079:51
- hel2034-button-groups:87
- hel910:116
- hel968:42, :67
- hel2010:311 (the `/SQL/` regex)

These match the 5.7 list. The HEL-1774 modal scroll-extent cases (cases.ts:78, :169) only open the Add source modal.
They do not click a type button.

**Consistency across the artifacts.**
- Proposal ("mounted once above the name field"), the connector-registry MODIFIED requirement (picker mounted once,
  above the name field and the kind-specific form), D5a, and tasks 3.4 and 5.6 agree.
- I found no new contradiction or placeholder.
- Every AC (1-8) still maps to tasks, as in round 2.

### Verdict: CONFIRM

### Non-blocking notes

- **D9 wording.** D9 says "`toRows` alone is preview-only". In the tree, `RestApiConnectorDriver.toRows` has no
  production caller. The preview uses `toRowsEither` (SourceRefreshPreviewOps.scala:96), and only the tests call
  `toRows`. The seam named is still right. Fix the parenthetical in the README so it does not repeat this claim.
- **RestRootSelector.rows signature.** `rows(json, rootSelector)` takes no config. The Sheets ticket's row-shape option
  means widening that signature and its five call sites. The README's step could say so, so the later ticket doesn't
  look for a config hook that isn't there.
- **Stale comments to sweep with 3.5:**
  - AddSourceModal.restApi.test.tsx:21 and AddSourceModal.test.tsx:20 ("SourceTypeToggle fetches GET /api/connector-types");
  - connectorService.ts:4;
  - e2e/hel910-pipeline-to-dashboard-flow.spec.ts:100 (refers to SourceTypeToggle.tsx's displayName);
  - ConnectorDriver.scala:110 and PipelineRowJson.scala:87 (both cite `RestApiConnectorDriver.toRows`, which is still
    accurate, so this is optional).
- **"HEL-1774 modal budget is at 91 of 90" (D5a).** I did not verify this. It is only the rationale for requesting one
  endpoint, and the plan holds without it.
- **Red run for 5.7a.** The red run for 5.7a will mostly fail on locators (role group → radiogroup) before any
  geometry assertion runs. When the executor records red, at least one run must reach the gap assertions with the new
  order, for example with the locator already migrated. That shows the geometry assertions are failable.
- **PR body.** As planned, the PR body must state the picker-first order and the new first tab stop.

### Follow-up triage (not filed)

- None.
