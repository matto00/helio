## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed tree: HEAD bc6eafd4b13225a70dfd20440a708b441165914f (= origin/main; the change dir is untracked planning output).
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=bug/contain-list-table-overflow/hel-1026`.

### What I verified (with evidence)

- **Round-1 change requests are addressed.** design.md Context and proposal.md now list all seven uncontained table
  scrollers and their CSS files; D1/tasks 1.4-1.5 measure each against its host and name `.usage-card__table-scroll` as
  the first probe candidate and the source detail panel as the hel2010 surface; D2/tasks 2.1, 2.2, 2.4 cover all seven
  (usage-card sticky header check included); D3 requires twelve TABLE_SCROLLERS and a red run that names every
  uncontained one; standing constraint C1 makes the guard's discovery output the authoritative inventory. The round-1
  non-blocking notes (two-value shorthand, `overflow: hidden` scope, e2e-mutation-stays-green fallback, reasons that name
  contents) were all folded into D3.
- **Inventory re-derived.** `git grep -nE 'overflow(-x|-inline)?\s*:\s*[^;]*(auto|scroll|overlay)' -- 'frontend/src/**/*.css'`
  and `git grep -nE '<table\b' -- 'frontend/src/**/*.tsx'`: the twelve scrollers named in Context are the table-wrapping
  hits of that pattern. The "shared table call sites" of AC3 are SortableTable's four consumers
  (`git grep SortableTable` imports: AuditEventTable, ConnectorsPage, PipelineListTable, SourceListTable); all four
  scrollers are in the plan's already-contained set and in TABLE_SCROLLERS.
- **Scope/overlap/migration.** Connectors change limited to the comment (proposal Impact, D4); no migration; no new e2e
  spec (driver brief: prove the existing guard by mutation) — D3 and task 3.3 do this, with a defined "green under
  mutation = finding" fallback. Red-first ordering stated (3.1 before 2.2). No placeholders/TBDs.

### Verdict: REFUTE

One defect in the guard design (D3), the part of this change that AC3 and the spec's second requirement rest on.

**D3's discovery misses every scroller declared with `overflow-y` / `overflow-block` alone.** Per CSS Overflow 3, when one
axis is non-`visible` and the other is `visible`, the `visible` one computes to `auto`; the tree itself documents this
(DashboardList.controls.css:198-200: "`overflow-y: auto`, which per the CSS single-axis-overflow rule also computes
overflow-x: auto"). Such a box is a scroll container on both axes and, if unpositioned, has exactly the same
containing-block gap. `git grep -nE '^\s*overflow-(y|block)\s*:\s*(auto|scroll|overlay)' -- 'frontend/src/**/*.css'` = 31
rules that D3's discovery (`overflow`, `overflow-x`, `overflow-inline` only) never sees. At least one is a live,
unpositioned table scroller today:

- `.panel-content--table` (PanelContent.layout.css:86-88 `overflow-y: auto`; its other rules at :109 and :179 declare no
  `position`) directly wraps `<table className="panel-content__table">` (TableRenderer.tsx:308-309) and hosts the
  DataGrid frame (TableRenderer.tsx:232; DataGrid.tsx:163/212 comments).

So, as designed, the guard cannot satisfy the spec scenario "a stylesheet adds a new horizontal scroller ... THEN the
automated check fails": the most common way to write a capped-height table wrapper (`max-height; overflow-y: auto`) would
pass unclassified, and the plan's inventory is still incomplete by one site (contrary to C1, which only works if the
discovery is complete).

A related ambiguity two implementers would read differently: `.markdown-panel` (MarkdownPanel.css:3-4, `overflow: auto`)
renders GFM (`remarkGfm`, MarkdownPanel.tsx:2/23), so it can wrap a `<table>`. It will be discovered, but D3's rule
("reason names what the scroller contains") gives no answer for a mixed-content scroller that may contain a table.

### Change Requests

1. **design.md D3 (and tasks.md 3.1):** extend discovery to rules declaring `overflow-y` or `overflow-block` as
   `auto | scroll | overlay` (they compute `overflow-x: auto` when x is unset/visible), cite the single-axis rule, and add
   a parser self-test for that case. If the executor finds a rule where the other axis is explicitly `hidden`/`clip`,
   classification still applies (it is still a scroll container). The 31 extra hits are mostly non-table (menus, sheets,
   lists) and need only a one-line reason each.
2. **design.md Context / proposal.md What Changes + Impact / D1 / D2 / tasks 1.5, 2.1, 2.2, 2.4:** add
   `.panel-content--table` (PanelContent.layout.css; host: a table panel's card on the dashboard grid) as the eighth
   uncontained table scroller: measure against the panel card, audit descendants (it hosts the DataGrid's own sticky
   cells and the HEL-2029 backdrop-filter path the comment at PanelContent.layout.css:102-107 describes), contain, and
   screenshot both themes. Keep "discovery output is authoritative" — any further table scroller the widened discovery
   finds gets the same treatment.
3. **design.md D3 classification rule:** state how mixed-content scrollers are classified. Recommended: a scroller whose
   content can render a `<table>` (e.g. `.markdown-panel` via GFM) is a TABLE_SCROLLER, unless every table it can render
   is already wrapped by its own contained scroller (then NON_TABLE with that reason, naming the inner scroller). Apply
   the decision to `.markdown-panel` explicitly in the plan.

### Non-blocking notes

- `.pipeline-detail-page__river` (PipelineDetailPage.base.css:9-13, `overflow-y: auto`, static) hosts the cast/rename
  step tables directly; its parent `.pipeline-detail-page` is `overflow: hidden; position: relative`, so it is likely
  harmless, but CR1's discovery will surface it and the classification should record why.
- `AgentMemoryList.tsx:91` renders a table with no scroller at all; a wide one would overflow its parent rather than
  leak through a scroller. Out of this ticket's mechanism; worth one line in the measurements if seen on the settings page.
- Keep the guard file under ~200 lines as D3 says; the widened discovery list makes a helper split more likely.
