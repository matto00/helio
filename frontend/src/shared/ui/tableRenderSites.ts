// HEL-1026: every non-test .tsx file that renders a `<table>`, and the scroller that holds it. The CSS guard
// (`tableScrollerContainment.css.test.ts`) only sees scrollers a stylesheet declares, so a table with NO scroller is
// invisible to it; `tableRenderSites.test.ts` closes that gap by requiring each `<table` file to be listed here.
// Keys are paths under `frontend/src/`; every selector must be a TABLE_SCROLLERS entry (`tableScrollerInventory.ts`).

export type TableSite =
  /** The scroller's class is applied in this very file, around the `<table>`. */
  | { scrollers: string[]; where: "in-file" }
  /** The `<table>` is hosted by a scroller another file applies (a caller, a shared wrapper component or a dialog body). */
  | { scrollers: string[]; where: "host"; why: string }
  /** No scroller by design: the table cannot be wider than its box, with the measurement that shows it. */
  | { scrollers: []; where: "none"; why: string };

export const TABLE_SITES: Record<string, TableSite> = {
  "features/adminUsage/ui/UsageCard.tsx": {
    scrollers: [".usage-card__table-scroll"],
    where: "in-file",
  },
  "features/assistant/ui/assistantMarkdownComponents.tsx": {
    scrollers: [".message-turn__table-scroll"],
    where: "in-file",
  },
  "features/panels/ui/renderers/TableRenderer.tsx": {
    scrollers: [".panel-content--table"],
    where: "in-file",
  },
  "features/pipelines/ui/liveOutput/LiveOutputRender.tsx": {
    scrollers: [".live-output__table-scroll"],
    where: "in-file",
  },
  "features/pipelines/ui/outputEditor/OutputPreviewPane.tsx": {
    scrollers: [".output-preview-pane__table-section"],
    where: "in-file",
  },
  "features/pipelines/ui/stepConfigs/CastFieldsConfig.tsx": {
    scrollers: [".spine-body__editor", ".mobile-body"],
    where: "host",
    why: "the op editor panes on desktop (spine) and phone (mobile body)",
  },
  "features/pipelines/ui/stepConfigs/RenameFieldsConfig.tsx": {
    scrollers: [".spine-body__editor", ".mobile-body"],
    where: "host",
    why: "the op editor panes on desktop (spine) and phone (mobile body)",
  },
  "features/settings/ui/AgentMemoryList.tsx": {
    scrollers: [],
    where: "none",
    why: "width 100% and wrapping cells: main stays flush at 375/390/430 with a 300-character unbroken word (evidence/measurements-unscrolled-tables.txt)",
  },
  "features/settings/ui/ApiTokensSection.tsx": {
    scrollers: [".api-tokens-section__table-scroll"],
    where: "host",
    why: "ApiTokensTableScroll applies the class",
  },
  "features/sources/ui/FieldDeclarationTable.tsx": {
    scrollers: [".field-declaration-table__scroll"],
    where: "in-file",
  },
  "features/sources/ui/InferredFieldsTable.tsx": {
    scrollers: [".ui-modal__body"],
    where: "host",
    why: "rendered only inside the add-source dialog body",
  },
  "features/sources/ui/SourceDetailPanel.tsx": {
    scrollers: [".source-detail-panel__schema-table-wrapper"],
    where: "in-file",
  },
  "features/sources/ui/SourcePreviewSkeleton.tsx": {
    scrollers: [".ui-data-grid"],
    where: "in-file",
  },
  "features/sources/ui/forms/StaticSourceForm.tsx": {
    scrollers: [".add-source-modal__table-wrap"],
    where: "in-file",
  },
  "shared/ui/DataGrid.tsx": { scrollers: [".ui-data-grid"], where: "in-file" },
  "shared/ui/SortableTable.tsx": {
    scrollers: [
      ".pipeline-list-table__scroll",
      ".source-list-table__scroll",
      ".connectors-page__scroll",
      ".audit-event-table__scroll",
    ],
    where: "host",
    why: "each caller passes its own scrollClassNames",
  },
};
