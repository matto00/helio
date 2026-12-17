## Context

See proposal.md (Why). Current state on `main` (bc6eafd4b), verified by the orchestrator before planning:

- Already contained (`position: relative` on the scroller): `.connectors-page__scroll` (ConnectorsPage.css, HEL-1022),
  `.pipeline-list-table__scroll` (PipelineListTable.css:27-34) and `.source-list-table__scroll`
  (SourceListTable.css:115-122), both added by HEL-2078 (611952caa) after a measured 393 px leak at 390 px;
  `.api-tokens-section__table-scroll` (ApiTokensSection.css, HEL-1858); `.audit-event-table__scroll`.
- Not contained (static scroller that wraps a `<table>`), seven found by skeptic round 1 against every
  `overflow: auto|scroll` rule and the `<table>` render sites: `.ui-data-grid` (shared/ui/DataGrid.frame.css),
  `.message-turn__table-scroll` (assistant/ui/AssistantMarkdown.css), `.add-source-modal__table-wrap`
  (sources/ui/AddSourceModal.css), `.live-output__table-scroll` (pipelines/ui/liveOutput/LiveOutputColumn.css),
  `.source-detail-panel__schema-table-wrapper` (sources/ui/SourceDetailPanel.css),
  `.output-preview-pane__table-section` (pipelines/ui/outputEditor/OutputEditorSheet.css), `.usage-card__table-scroll`
  (adminUsage/ui/UsageCard.css; holds a `.sr-only` caption and a sticky header). Skeptic round 2 added an eighth,
  found only through the single-axis rule (`overflow-y: auto` alone makes `overflow-x` compute to `auto`, as recorded
  at DashboardList.controls.css:198-200): `.panel-content--table` (panels/ui/PanelContent.layout.css, `overflow-y`
  only, no `position`), which wraps the table panel's `<table className="panel-content__table">` (TableRenderer.tsx)
  and the DataGrid frame. Mixed-content candidate: `.markdown-panel` (MarkdownPanel.css, `overflow: auto`) renders GFM
  tables; it is a table scroller unless every table it renders already sits in its own contained scroller (D3 rule).
  This hand inventory is a starting
  point only: the guard's discovery output (D3) is the authoritative inventory, and any table scroller it finds that is
  not listed here gets the same measurement, audit, containment and screenshots.
- Existing guard: `e2e/hel2078-folder-header-pinned.spec.ts` asserts `main` `scrollWidth - clientWidth == 0` at 390 px
  for sources, pipelines and connectors in both themes. It has never been shown red by mutation. It does not run at
  375/430 and covers no other scroller. `hel1585-document-never-scrolls-route-tour` is vertical only.
- Two competing explanations of the leak exist in the tree: ConnectorsPage.css says a static scroller lets a
  `table-layout: auto` table's intrinsic width leak into an ancestor; ApiTokensSection.css says an absolutely
  positioned descendant (`.sr-only` header text) is not clipped by a scroller that is not its containing block. Per
  CSS Overflow 3 a scroller clips in-flow descendants regardless of `position`, so the second is the likelier root
  cause. Neither is probe-confirmed in this change yet.

## Goals / Non-Goals

**Goals:** a probe-confirmed mechanism; raw measurements at 375/390/430 px; containment on every table scroller where
the mechanism can apply; one mutation-failable guard over every table scroller; the stale comment gone.

**Non-Goals:** visual changes to any table; non-table scrollers (code blocks, tab bars, chip rows) unless measured to
leak; duplicating the HEL-2078 e2e check.

## Decisions

### D1. Measure and probe first, in the running app

Before any CSS edit (systematic-debugging law), in the running app (StrictMode on, lane DB, light and dark):
- Seed realistic wide content: pipelines/sources/connectors with names of 80+ characters, enough rows, every column.
- For each list page at 375/390/430 px, record `main.app-content` `scrollWidth`/`clientWidth` and `scrollLeft` after
  an attempted sideways pan, with the containment rule present and with it removed (DevTools-style live style
  override, not a committed edit). Do not measure `document.documentElement`.
- Probe the mechanism: with the rule removed, list the absolutely positioned descendants of the scroller whose
  containing block is outside it, and test whether hiding them (or the `.sr-only` text) alone removes the leak.
- Repeat for each of the eight uncontained table scrollers (Context; plus `.markdown-panel` if D3 classifies it as a
  table scroller), against the surface that hosts each (main, the conversation scroller, the dialog body, the output
  editor sheet, the source detail panel, the settings usage card, the dashboard panel grid for table/markdown panels).
  `.usage-card__table-scroll` (`.sr-only` caption) is the first probe candidate for the absolute-descendant mechanism.
  The source detail panel is the surface of the hel2010-source-warning-spacing tests: a failure there after this change
  is a finding, not a flake.
- Commit raw output (`measurements.txt` / `.json`) under the change dir; red runs are verbatim runner/tool output.

Alternative rejected: jsdom measurement. jsdom has no layout; `scrollWidth` is always 0 there.

### D2. Containment is `position: relative` on the scroller

Match the five existing contained scrollers: one declaration, no visual change, does not create a stacking context
(no `z-index`). Apply to all eight uncontained table scrollers (Context, plus `.markdown-panel` if classified a table
scroller) unless D1 shows that a scroller's absolute
descendants rely on an outer containing block (then record why and contain another way, e.g. a positioned inner
wrapper). Check each for existing absolute/sticky descendants and screenshot before/after in both themes; a moved
element is a finding. Confirm the usage card's sticky header (UsageCard.css) still pins while its table scrolls. For
`.panel-content--table`, audit the sticky header/pinned cells and the HEL-2029 backdrop-filter path, and screenshot a
table panel (pinned columns, filters expanded) on a dashboard with a background, both themes.

Alternative rejected: `contain: paint` / `overflow: clip` on an ancestor. Larger blast radius (clips focus rings and
menus on the page) and inconsistent with the five existing fixes.

### D3. One static jest guard over every scroller, plus a mutation run of the e2e check

New `frontend/src/shared/ui/tableScrollerContainment.css.test.ts` (keep under ~200 lines; split helpers if larger):
- Discovery: read every `.css` under `frontend/src` and collect each rule that declares `overflow`, `overflow-x` or
  `overflow-inline`, `overflow-y` or `overflow-block` as `auto`, `scroll` or `overlay`, including the two-value
  `overflow: <x> <y>` shorthand where either value is one of those (a single-axis `overflow-y: auto` box also scrolls
  sideways, because `overflow-x` then computes to `auto`). The parser has its own self-tests over inline fixtures: a
  comma-separated selector list, a rule inside `@media`, the two-value shorthand, and an `overflow-y`-only rule. `overflow: hidden`/`clip` rules are out of scope: none in the tree wraps a table today
  (the executor verifies this from the discovery output and records it), and a hidden box is not a user-pannable
  table scroller; if the executor finds one that wraps a table, it is classified and contained like the rest.
- Classification: every discovered rule's selector must appear in exactly one of two lists in the test: TABLE_SCROLLERS
  (must declare `position: relative | absolute | fixed | sticky` in the same rule or another rule for the same
  selector in the same file) or NON_TABLE_SCROLLERS (each with a one-line reason that names what the scroller contains,
  e.g. "`<pre>` code block", "tab bar"). An unclassified rule fails, naming file and selector, so a new scroller cannot
  ship unexamined.
- Mixed content: a scroller that can render a table anywhere inside it (e.g. `.markdown-panel` with GFM tables) is a
  TABLE_SCROLLER, unless every table it can render sits in its own contained scroller that is itself in
  TABLE_SCROLLERS; that exception is written as its NON_TABLE reason, naming the inner scroller. A scroller whose
  parent is `overflow: hidden` + positioned (e.g. `.pipeline-detail-page__river`) is classified by what it contains,
  and the reason records the parent.
- TABLE_SCROLLERS covers all thirteen table scrollers in Context (five contained, eight not; fourteen with
  `.markdown-panel`) plus any more the discovery finds. The red run (before containment) must name every uncontained table scroller, so the red output itself shows the
  inventory is complete.
- Mutation proof (committed as .txt): removing `position: relative` from each of the pipelines, sources and connectors
  scrollers turns the test red naming it; adding a fake unclassified scroller turns it red.

The e2e check stays where it is (no duplicate spec). Mutation proof: with `position: relative` removed from
`.pipeline-list-table__scroll`, run `e2e/hel2078-folder-header-pinned.spec.ts` (that file only, 2 workers) and commit the
red output; restore and commit the green run. If that mutation leaves the spec green, it is a finding about the guard
(e.g. the seeded content no longer triggers the leak), not a pass: record it, then mutate a site where D1 measured a
real leak or strengthen that spec's seed so the mutation goes red. The static guard proves the declaration is present;
the e2e mutation run ties the declaration to behaviour, so both stay.

Alternative rejected: a new e2e spec measuring every table at three widths. It duplicates hel2078's assertion, costs CI
minutes (shard budget), and the static guard is what catches the next new scroller.

### D4. Replace the ConnectorsPage.css comment with a short pointer

Delete the HEL-1022 paragraph that names PipelineListTable as "tracked separately". Leave at most two lines stating the
probe-confirmed mechanism (from D1) and pointing at the guard. Same short wording on the other contained scrollers is
optional; do not rewrite HEL-2078's comments beyond correcting a mechanism D1 refutes. Connectors CSS change is limited
to this comment (HEL-1025 concurrent).

## Risks / Trade-offs

- [`position: relative` on `.ui-data-grid` moves an absolutely positioned descendant (resize handle, sticky cell,
  tooltip)] → D2 audit of descendants + before/after screenshots of a source preview and a table panel, both themes.
- [Discovery regex misses a selector list or nested rule] → the guard parses rule blocks with comments stripped and
  handles comma-separated selectors; a known-missed case is added as a test of the parser itself.
- [The ticket's original mechanism is wrong] → D1 probe decides; comments are corrected to what was measured.
- [HEL-2078 e2e at 390 px with seeded names could pass vacuously if the table does not overflow] → that spec already
  asserts the scroller overflows (`scrollWidth > clientWidth`) before its page check; the mutation run proves it.

## Migration Plan

None. CSS and tests only; rollback is a revert.

## Probe-Confirmed Root Cause (executor, systematic-debugging law)

Raw output: `evidence/measurements-list-pages.txt` (probe at the end), `evidence/measurements-other-scrollers.txt`.

- **Premise.** HEL-2078 had already contained the pipelines and sources list scrollers. With that rule live-removed
  the pipelines list leaks at 375/390/430 px in both themes (`main.scrollWidth` 780 against 375/390/430, `scrollLeft`
  405/390/350). With it present every list is flush (`scrollWidth == clientWidth`). Sources and connectors do not leak with
  the seeded data even with the rule removed, although the connectors table is 1018 px wide in a 327 px scroller.
- **Mechanism (refutes the ConnectorsPage.css text).** The table's intrinsic width is not the cause. The pipelines list leaks
  through one absolutely positioned `span.sr-only` in its table whose containing block lies outside the scroller
  (`offsetParentIsInsideScroller=false`). A scroller clips only descendants whose containing block chain runs through it.
  Evidence: hiding only that element takes `main.scrollWidth` from 780 to 390; `overflow-x: hidden` on the scroller leaves
  780; `position: relative` or `contain: paint` on the scroller gives 390. This matches the ApiTokensSection.css
  explanation, not the original ConnectorsPage.css one, which this change replaced.
- **Applies to every table scroller.** A canary `.sr-only` in a 900 px table inside each real CSS class leaks (`main.scrollWidth`
  829-849 against 390) with the scroller static and not with it relative, for all ten uncontained scrollers and, as control,
  for `.ui-modal__body` and `.pipeline-list-table__scroll` when forced static. Real renderers that put an absolutely
  positioned descendant in a scrolled table today: the pipelines list (`th .sr-only`), the sources list (Actions header
  `.sr-only`, dormant while the table fits) and the usage card (`caption.sr-only`); the other scrollers are preventive.
- **D3 discovery classification (guard output).** Table scrollers (18 after cycle 2, `shared/ui/tableScrollerInventory.ts`): the ten
  that were uncontained, `.field-declaration-table__scroll` (added in cycle 2), plus `.pipeline-list-table__scroll`, `.source-list-table__scroll`, `.connectors-page__scroll`,
  `.audit-event-table__scroll`, `.api-tokens-section__table-scroll`, `.mobile-body` and `.ui-modal__body` (HEL-1774)
  already contained. Non-table scrollers: 36, each with a reason. `.output-schema-disclosure__panel` renders field-name
  chips (SchemaFieldViewer `fieldsContainer` is a chip `div`), not a table, so it is non-table. `.spine-body__editor` and
  `.mobile-body` host the cast/rename op editors' `<table>` directly, so they are table scrollers (`.spine-body__editor`
  was uncontained and is now contained). Output-hosting panel scrollers (`.public-dashboard-viewer__card-body`,
  `.story-card--full`, the mobile output cap) are non-table by the mixed-content exception: their tables sit in
  `.ui-data-grid` / `.panel-content--table`, both table scrollers.
- **Cycle 2 correction (evaluation-1.md).** Cycle 1 recorded the source detail page's `main.scrollWidth` 401 against 390
  as "not a table". That was wrong: the hide-set I used (the DataGrid and the schema wrapper) never hid the real cause,
  the unscrolled `add-source-modal__fields-table` that `FieldDeclarationTable` renders on every static source's detail
  page. It is 356-365 px wide in a 283-338 px column with no clipping ancestor, so `main` panned 11-35 px at 375 and
  390 px (410 for a one-column source), light and dark; it fits at 430 px. This is a second mechanism: a table too wide
  for its box with no scroller at all, not the `.sr-only` escape. Fixed with `.field-declaration-table__scroll`
  (`position: relative; overflow-x: auto; min-width: 0`); `main` is flush at 375/390/430 afterwards
  (`evidence/measurements-unscrolled-tables.txt`, `evidence/after-cycle2.txt`).
- **Tables with no scroller.** The CSS guard only discovers scrollers a stylesheet declares, so an unwrapped table is
  invisible to it. `shared/ui/tableRenderSites.test.ts` closes that: every non-test `.tsx` file with a `<table` must be
  listed in `tableRenderSites.ts` with its scroller (in-file class, a host scroller, or `none` with a measurement). The
  16 sites were enumerated; only FieldDeclarationTable lacked a scroller and leaked, the settings agent-memory table
  also has none but stays flush with a 300-character unbroken word (listed as `none`). Limits, stated in the test: a
  table built other than as JSX `<table`, and an inline `style` overflow scroller, are not seen.
- **Guard hole closed.** `discoverScrollers` now treats a selector as uncontained when any rule for it in the same file
  resets `position` to `static`, `initial`, `unset` or `revert` (for example a phone-width `@media` override); a self-test
  and a real-CSS mutation prove it.

## Planner Notes

- Self-approved: restated scope after premise validation (HEL-2078 already fixed pipelines/sources); the driver brief
  directs exactly this. No escalation needed.
- Self-approved: no new e2e spec (driver brief: prove the existing guard by mutation rather than duplicate it).
