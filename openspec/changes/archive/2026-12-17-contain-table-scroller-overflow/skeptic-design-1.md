## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed tree: HEAD bc6eafd4b13225a70dfd20440a708b441165914f (worktree branch bug/contain-list-table-overflow/hel-1026;
the change dir is untracked planning output). Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=bug/contain-list-table-overflow/hel-1026`.

### What I verified (with evidence)

- **Premise claims hold.** `.pipeline-list-table__scroll` (PipelineListTable.css:27-34) and `.source-list-table__scroll`
  (SourceListTable.css:115-122) both carry `position: relative` with HEL-2078 comments; `.connectors-page__scroll`,
  `.api-tokens-section__table-scroll` (ApiTokensSection.css:130-136) and `.audit-event-table__scroll`
  (AuditEventTable.css:7-11) are positioned too. The ConnectorsPage.css paragraph (lines 52-74) still says
  "`PipelineListTable` has the same latent gap, tracked separately" — stale, and AC4's target.
- **Existing e2e guard.** `e2e/hel2078-folder-header-pinned.spec.ts:102-141` runs at 390 px only (light+dark, the three
  list pages), asserts the scroller overflows first (`:132`, so it is not vacuous by construction) and then
  `main.scrollWidth - main.clientWidth == 0` (`:140`). Design's description is accurate. The hel1585 tour being
  vertical-only was accepted from the premise file; not load-bearing for this verdict.
- **The three named uncontained scrollers are real**: `.ui-data-grid` (DataGrid.frame.css:63-66, `overflow: auto`),
  `.message-turn__table-scroll` (AssistantMarkdown.css:102-105), `.add-source-modal__table-wrap`
  (AddSourceModal.css:308-310). For `.ui-data-grid`, the absolutely positioned descendants (DataGrid.cells.css:38/55/72)
  sit inside `position: sticky` header cells, which already are their containing block, so D2's
  `position: relative` should not move them — the planned audit (2.1) is still right to check.
- **Mechanism.** The design's reasoning that the absolute-descendant explanation (ApiTokensSection.css:131-132) is the
  likelier cause is independently corroborated in the tree: OutputEditorSheet.css:28-32 (HEL-1763) records the same
  `.sr-only`-containing-block finding. Planning to probe-confirm before editing (D1) is correct.
- **Guard feasibility.** jest `testMatch` is `src/**/*.test.ts(x)` (frontend/jest.config.cjs:7) and there is precedent
  for CSS-reading static tests (`src/app/App.dashboardTexture.css.test.ts`,
  `features/assistant/ui/ToolCallIndicator.css.test.ts`). Discovery space is small:
  `git grep -E 'overflow(-x|-inline)?\s*:\s*(auto|scroll)' -- 'frontend/src/**/*.css'` = 27 rules in 22 files, so the
  TABLE/NON_TABLE classification is tractable. No inline TSX `overflow: auto|scroll` styles exist today (only comments).
- **Scope/overlap.** Connectors change limited to the comment (HEL-1025 concurrent) — stated in proposal Impact and D4.
  No migration. Red-first ordering is stated (3.1 "before 2.2").

### Verdict: REFUTE

The plan's inventory of uncontained table scrollers — which drives D1's measurements, D2's containment, and tasks
1.5/2.1/2.2/2.4 — is wrong by omission. Reading every `overflow: auto|scroll` rule against the `<table>` render sites
(`git grep -n '<table\b' -- 'frontend/src/**/*.tsx'`) finds **four more static table scrollers with no
`position`** that the artifacts never name:

| Scroller | CSS | Wraps a table at |
| --- | --- | --- |
| `.live-output__table-scroll` | LiveOutputColumn.css:96-98 (`overflow: auto`) | LiveOutputRender.tsx:198-199 |
| `.source-detail-panel__schema-table-wrapper` | SourceDetailPanel.css:181-185 (`overflow: auto`) | SourceDetailPanel.tsx:298-299 |
| `.output-preview-pane__table-section` | OutputEditorSheet.css:159-162 (`overflow: auto`) | OutputPreviewPane.tsx:202-203 |
| `.usage-card__table-scroll` | UsageCard.css:50-54 (`overflow: auto`) | UsageCard.tsx:39-41 — contains a `.sr-only` `<caption>`, i.e. exactly the absolute-descendant mechanism ApiTokensSection.css names |

AC2 is "apply the containment fix wherever the mechanism applies". As written, the executor would measure, audit,
screenshot and contain only three scrollers, and the guard's "every discovered rule must be classified" step would
later force a decision on these four with no measurement, descendant audit or before/after screenshots planned —
or invite classifying them NON_TABLE to keep the plan's task list closed. This is the stale-enumeration trap the
premise validation was meant to close; it reproduced in the plan itself.

### Change Requests

1. **design.md Context + proposal.md (What Changes, Impact):** add the four scrollers above to the "Not contained" list
   (seven total), and list their CSS files in Impact (LiveOutputColumn.css, SourceDetailPanel.css,
   OutputEditorSheet.css, UsageCard.css). Better: state that the authoritative inventory is the guard's discovery
   output (every rule the guard puts in TABLE_SCROLLERS), and that the named list is the known set at bc6eafd4b.
2. **design.md D1 / tasks.md 1.5:** measure each of the seven uncontained scrollers against its host surface (name the
   host for each new one: live-output column / pipeline editor, source detail panel, output editor sheet, admin usage
   card), with the rule present and live-removed. Name `.usage-card__table-scroll` (sr-only caption) as a probe
   candidate for the mechanism in 1.4, since it is a second natural instance of the absolute-descendant hypothesis.
   Note: SourceDetailPanel layout is the hel2010-source-warning-spacing surface the driver brief flags — say so in the
   plan, so a failure there after the change is treated as a finding.
3. **design.md D2 / tasks.md 2.1, 2.2, 2.4:** extend the absolute/sticky-descendant audit, the containment edit and the
   before/after screenshots (light+dark) to all seven. (`.usage-card__table-scroll` has a `position: sticky` header at
   UsageCard.css:70 — confirm it still pins.)
4. **design.md D3:** change "TABLE_SCROLLERS includes at least the eight named in Context" to the twelve (five already
   contained + seven), and require that task 3.1's red run lists every uncontained table scroller by name, so the red
   output itself proves the inventory is complete.

### Non-blocking notes

- Discovery: also match the two-value `overflow: <x> <y>` shorthand and `overflow-x: overlay` if present, and consider
  whether `overflow: hidden` table wrappers belong in scope (a hidden-overflow box is also a scroll container and does
  not clip absolute descendants whose containing block is outside it). If excluded, say why in the design.
- State the fallback if a mutation does not go red: if removing `position: relative` from
  `.pipeline-list-table__scroll` leaves `hel2078-folder-header-pinned` green, that is a finding about the guard (e.g.
  the seeded content no longer triggers the leak), not a pass; record it and either pick a mutation site where D1
  measured a real leak or strengthen the e2e seed.
- The static guard proves the declaration is present, not that the page does not scroll; the e2e mutation run is what
  ties the declaration to behaviour. Keep both, as planned.
- Classification into NON_TABLE_SCROLLERS is human judgment; require each reason to name what the scroller contains
  (e.g. "`<pre>` code block", "tab bar"), so a mis-classified table wrapper is visible in review.
