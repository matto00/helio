// HEL-1026: the classification behind `tableScrollerContainment.css.test.ts`. Keys are `<path under frontend/src>: <selector>`.

/** Scrollers whose box holds a `<table>` (or a DataGrid) with no inner contained scroller of its own: each must declare a
 *  containing-block `position`, so a wide table's overflow stays inside it instead of widening `main.app-content`. */
export const TABLE_SCROLLERS: string[] = [
  "features/adminUsage/ui/UsageCard.css: .usage-card__table-scroll",
  "features/assistant/ui/AssistantMarkdown.css: .message-turn__table-scroll",
  "features/audit/ui/AuditEventTable.css: .audit-event-table__scroll",
  "features/connectors/ui/ConnectorsPage.css: .connectors-page__scroll",
  "features/panels/ui/MarkdownPanel.css: .markdown-panel",
  "features/sources/ui/FieldDeclarationTable.css: .field-declaration-table__scroll",
  "features/panels/ui/PanelContent.layout.css: .panel-content--table",
  "features/pipelines/ui/PipelineListTable.css: .pipeline-list-table__scroll",
  "features/pipelines/ui/liveOutput/LiveOutputColumn.css: .live-output__table-scroll",
  "features/pipelines/ui/mobile/PipelineMobile.layout.css: .mobile-body",
  "features/pipelines/ui/mobile/PipelineMobile.sideways.css: .mobile-scroll",
  "features/pipelines/ui/outputEditor/OutputEditorSheet.css: .output-preview-pane__table-section",
  "features/pipelines/ui/spine/PipelineSpineLayout.css: .spine-body__editor",
  "features/settings/ui/ApiTokensSection.css: .api-tokens-section__table-scroll",
  "features/sources/ui/AddSourceModal.css: .add-source-modal__table-wrap",
  "features/sources/ui/SourceDetailPanel.css: .source-detail-panel__schema-table-wrapper",
  "features/sources/ui/SourceListTable.css: .source-list-table__scroll",
  "shared/ui/DataGrid.frame.css: .ui-data-grid",
  "shared/ui/Modal.css: .ui-modal__body",
];

const OUTPUT_HOST =
  "hosts an Output panel; its only tables render inside their own scrollers (.ui-data-grid, .panel-content--table), both in TABLE_SCROLLERS";

/** Scrollers that hold no table, each with what it contains. */
export const NON_TABLE_SCROLLERS: Record<string, string> = {
  "app/App.layout.css: .app-content":
    "the page scroller itself (main): the box a table must never widen, so it is the thing the guard protects",
  "app/shell/ContextList.css: .context-list__body": "the sidebar context list: navigation rows",
  "features/pipelines/ui/spine/StepPreviewTable.css: .step-preview__joined":
    "a list of joined-source sample lines (name, age, refresh)",
  "features/sources/ui/SampleNotLoaded.css: .sample-not-loaded":
    "the offer to load a billed sample: an empty state and one button",
  "features/assistant/ui/AssistantMarkdown.css: .message-turn__markdown pre":
    "a fenced `<pre>` code block",
  "features/assistant/ui/ToolCallIndicator.css: .tool-call-indicator__detail":
    "a `<pre>` of tool input/result JSON",
  "features/commandPalette/ui/CommandPalette.css: .command-palette__results":
    "the palette's result rows",
  "features/dashboards/tabs/ui/DashboardTabBar.css: .dashboard-tab-bar__strip":
    "the dashboard tab bar",
  "features/dashboards/ui/DashboardAppearanceEditor.css: .dashboard-appearance-editor__panel":
    "a popover of appearance form controls (colour, background, density)",
  "features/dashboards/ui/DashboardChipRow.css: .dashboard-chip-row": "a row of filter chips",
  "features/dashboards/ui/DashboardList.controls.css: .dashboard-list":
    "the dashboard list rows (list items, not a table)",
  "features/dashboards/ui/PublicDashboardViewerPage.css: .public-dashboard-viewer__card-body":
    OUTPUT_HOST,
  "features/panels/insight/InsightPanel.css: .insight-panel":
    "insight markdown limited to paragraphs/lists/code (InsightMarkdownView allowlist excludes tables)",
  "features/panels/provenance/ProvenancePopover.css: .provenance-popover":
    "a popover of provenance text rows",
  "features/panels/ui/MarkdownPanel.css: .markdown-panel pre": "a fenced `<pre>` code block",
  "features/panels/ui/OutputPicker.css: .output-picker__inner": "the output picker's option list",
  "features/panels/ui/PanelContent.layout.css: .panel-content--text":
    "a text panel: plain text (TextRenderer), no markdown tables",
  "features/panels/ui/PanelContent.layout.css: .panel-content--form":
    "a form panel: labelled inputs",
  "features/panels/ui/renderers/CollectionRenderer.css: .panel-content--collection":
    "a collection panel: item cards",
  "features/panels/ui/renderers/TimelineRenderer.css: .panel-content--timeline":
    "a timeline panel: event list",
  "features/panels/ui/detailModal/PanelDetailModal.binding.css: .panel-detail-modal__content":
    "the panel edit form: inputs and pickers",
  "features/panels/ui/detailModal/PanelDetailModal.binding.css: .panel-detail-modal__type-list":
    "the panel type chooser list",
  "features/panels/ui/detailModal/PanelDetailModal.sections.css: .panel-detail-modal__column-list":
    "the column checklist",
  "features/panels/ui/grid/MobilePanelStack.css: .mobile-panel-stack__item--output .panel-content":
    OUTPUT_HOST,
  "features/panels/ui/grid/story/StoryPanelCard.css: .story-card--full": OUTPUT_HOST,
  'features/panels/ui/grid/story/StoryPanelCard.css: .story-card--stack .story-card__member[data-panel-type="output"] .panel-content':
    OUTPUT_HOST,
  "features/pipelines/ui/OutputSchemaDisclosure.css: .output-schema-disclosure__panel":
    "a popover of field-name chips (SchemaFieldViewer fieldsContainer renders a chip div, not a table)",
  "features/pipelines/ui/PipelineDetailPage.base.css: .pipeline-detail-page__river":
    "the skeleton river (decorative placeholder blocks); parent page is overflow: hidden",
  "features/pipelines/ui/spine/PipelineSpineLayout.css: .spine-body__spine":
    "the step spine: step and output rows",
  "features/pipelines/ui/spine/PipelineSpineLayout.css: .spine-body__live-output-scroll":
    "the live Output column; its table sits in .live-output__table-scroll (TABLE_SCROLLERS)",
  "features/proposals/ui/ReviewDetails.css: .review-details__json": "a `<pre>` of proposal JSON",
  "shared/chrome/ActionsMenu.css: .popover__panel.actions-menu__panel": "a menu of action items",
  "shared/chrome/ErrorBoundary.css: .error-boundary__stack": "a `<pre>` stack trace",
  "shared/chrome/HelpOverlay.css: .help-overlay__list": "a list of keyboard shortcuts",
  "shared/chrome/MobileNavSheet.css: .mobile-nav-sheet__list": "navigation rows",
  "shared/chrome/MobileNavSheet.css: .mobile-nav-sheet__empty-wrap": "the empty-state message",
  "shared/ui/inputs.css: .ui-select__panel": "a select's option list",
  "shared/ui/toast.css: .toast__list": "toast messages",
};
