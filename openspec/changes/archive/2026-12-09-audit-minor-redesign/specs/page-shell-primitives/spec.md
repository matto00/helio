## MODIFIED Requirements

### Requirement: The nine listed routes render through PageShell/PageStatus, and through PageHeader only where they already have a title today
`SourcesPage`, `PipelinesPage`, `PipelineDetailPage`, `ChatPage`, `SettingsPage`, `ProposalReviewPage`,
`PatchSetReviewPage`, `PipelineProposalReviewPage`, and `CombinedProposalReviewPage` SHALL render their
top-level container through `PageShell` and their top-level fetch's loading/error state through
`PageStatus` instead of a hand-rolled equivalent. (`TypeRegistryPage`, `TypeDetailPage`, `MetricsPage`,
and `MetricDetailPage` are explicitly out of scope — see `design.md` Decision 0; they are removed
outright by HEL-909, not migrated here.) Of these nine, only `SettingsPage` renders an in-page title; it SHALL render that title through `PageHeader`.
`SourcesPage` and `PipelinesPage` (and the Connectors page) render no in-page title: the shell's visually hidden per-route heading
names the page, so a second visible title would repeat it.
`ChatPage` and `PipelineDetailPage` render no title today (`PipelineDetailPage` has only the bespoke
`PipelineDetailHeader` chip row) and SHALL NOT gain a `PageHeader` in this change (see `design.md`
Decision 4) — only their container/status presentation is migrated. No listed route's own `.css` file
SHALL retain a loading or error style rule once migrated, whether the route uses one `PageStatus`
instance (most routes) or several independent instances for independently-gated sections (`SettingsPage`,
per its own F-047 requirement) — either way, no bespoke loading/error CSS remains in the route's own
stylesheet once every instance is migrated.

#### Scenario: A migrated route's stylesheet has no loading/error rules
- **WHEN** a migrated route's `.css` file is inspected after migration
- **THEN** it contains no loading-state or error-state style rule (those now live in `PageStatus.css`)

#### Scenario: SettingsPage's independently-gated sections each migrate to their own PageStatus
- **WHEN** `SettingsPage` is inspected after migration
- **THEN** each of its three independently-fetched sections renders its own `PageStatus` instance, one
  section's failure does not affect another's rendering, and `SettingsPage.css` retains no loading/error
  rule

#### Scenario: Headers are visually consistent across the three routes that have one
- **WHEN** `SourcesPage`, `PipelinesPage` or the Connectors page is rendered
- **THEN** no `PageHeader` element is present (there is no in-page title) and the page is named by the shell's visually hidden heading
- **AND** `SettingsPage` still renders its title through `PageHeader`

#### Scenario: ChatPage and PipelineDetailPage render no PageHeader
- **WHEN** `ChatPage` or `PipelineDetailPage` is rendered after migration
- **THEN** no `PageHeader` element is present — `ChatPage` renders no title, and `PipelineDetailPage`
  renders only its existing `PipelineDetailHeader` chip row, unchanged

#### Scenario: Review routes render no PageHeader
- **WHEN** any of the four review routes is rendered
- **THEN** no `PageHeader` element is present, matching their pre-existing header-less, single-purpose
  hand-off structure
