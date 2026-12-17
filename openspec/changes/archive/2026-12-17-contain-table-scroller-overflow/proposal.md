## Why

A table inside a horizontal scroller can still widen `main.app-content` and drag the whole page sideways (HEL-1022:
1141 px of scroll width at 430 px). Connectors, and later pipelines and sources (HEL-2078), were fixed one at a time by
giving the scroller `position: relative`. Nothing stops the next table scroller from shipping without it, the other
table scrollers were never checked, and a stale `ConnectorsPage.css` comment still stands in for this ticket.

## What Changes

- Measure, in the running app at 375/390/430 px with wide content, `main.app-content` `scrollWidth` vs `clientWidth`
  on the pipelines, sources and connectors lists and every other page that hosts a table scroller; commit the raw
  measurements, with and without the containment rule.
- Confirm the leak's real mechanism with a probe and record it in one place (the comment in `ConnectorsPage.css` gives
  an explanation that is not yet probe-confirmed).
- Give every table scroller that lacks one its own containing block, unless a measurement shows it cannot apply.
  Today eight: `.ui-data-grid`, `.message-turn__table-scroll`, `.add-source-modal__table-wrap`,
  `.live-output__table-scroll`, `.source-detail-panel__schema-table-wrapper`, `.output-preview-pane__table-section`,
  `.usage-card__table-scroll`, `.panel-content--table` (and `.markdown-panel` if it can render an uncontained table);
  the guard's discovery output is the authoritative inventory.
- Add one guard, failable by mutation, covering every table scroller, so a new or edited scroller without containment
  fails CI; show by mutation that the existing HEL-2078 e2e check goes red when the rule is removed.
- Remove the `ConnectorsPage.css` comment that stands in for this ticket.

## Capabilities

### New Capabilities

- `table-scroller-containment`: a table's horizontal scroller contains its overflow, so the page body never scrolls
  sideways because of a table, and every table scroller is covered by a guard.

### Modified Capabilities

None.

## Impact

- CSS only: `ConnectorsPage.css` (comment), `shared/ui/DataGrid.frame.css`, `assistant/ui/AssistantMarkdown.css`,
  `sources/ui/AddSourceModal.css`, `pipelines/ui/liveOutput/LiveOutputColumn.css`, `sources/ui/SourceDetailPanel.css`,
  `pipelines/ui/outputEditor/OutputEditorSheet.css`, `adminUsage/ui/UsageCard.css`,
  `panels/ui/PanelContent.layout.css`, possibly `panels/ui/MarkdownPanel.css`; possibly no change to
  pipelines/sources list CSS (already contained by HEL-2078).
- A new jest guard under `frontend/src/shared/ui/`; evidence under the change directory.
- No backend, schema, API or migration change. HEL-1025 (connectors UI) runs concurrently: the connectors edit is
  limited to the comment.

## Non-goals

- Redesigning any table, column widths, or the scroll-edge shadows.
- Non-table scrollers (code blocks, tab bars, chip rows), except where a measurement shows the same leak.
- Vertical document scroll (owned by HEL-1585's route tour).
