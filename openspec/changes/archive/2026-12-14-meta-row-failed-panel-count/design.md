## Context

`DashboardMetaRow` reads panels through `panelsSettledFor(state.panels, selectedDashboardId)`, falling back to
`NO_PANELS` otherwise. `fetchPanels.rejected` sets `items: []`, `status: "failed"` and leaves `loadedDashboardId` at the
requested dashboard (set by `pending`), so `panelsSettledFor` is false, the meta hooks derive `panelCount: 0`, and
`DashboardMetaFacts` renders `panelCountText(0)` = "0 panels" unconditionally. `PanelList` renders the error banner
(`StatusMessage status="failed"`) from the same `status === "failed"`.

## Goals / Non-Goals

Goals: no panel count on a failed list; empty-success and loading render exactly as today.
Non-goals: the loading state's "0 panels" (follow-up candidate), the phone line, the banner itself.

## Decisions

### D1: Omit the count fact; do not add a failure fact

The panel area already shows the visible, intent-error banner with Retry (DESIGN.md section 7). A second "failed to
load" string in the muted mono meta row would duplicate it in weaker styling. The meta row spec's existing rule (a fact
the client cannot determine is omitted, never made up) is the governing principle, so the count is omitted.
Alternative rejected: a "panels unavailable" fact, which duplicates the banner and adds copy to a row designed to state
facts.

### D2: The failed condition is computed in `DashboardMetaRow` and passed as a prop

`panelListFailed = state.panels.status === "failed" && state.panels.loadedDashboardId === selectedDashboardId`.
Scoping on `loadedDashboardId` matters only in the frame where the selection has changed and no `fetchPanels.pending`
for the new dashboard has been dispatched yet (`pending` resets `status` to `loading` and `loadedDashboardId` to the new
id). It does not protect against a late `rejected` of a superseded fetch: that reducer ignores `meta.arg`, so it marks
the newly selected dashboard failed, and the banner shows the failure for it too. That is pre-existing and consistent
with the banner; out of scope. `DashboardMetaFacts` gains an optional `showCount` prop (default `true`) — when false
the count `<span>` is not rendered and the count text is excluded from the facts' `title`; when the resulting
`fullText` is empty the `title` attribute is omitted rather than rendered as `title=""`. The pure derivation
(`dashboardMeta.ts`, `panelCount: number`) is left unchanged: whether the count is known is a load-state fact, not a
derivation from panels.

### D3: Every tier, and the other facts

At the narrowest tier (`countOnly`) the facts are the count alone; on failure the facts paragraph renders with no count
(and "View only" for a viewer, which leads every tier today). The `<p>` stays mounted so the row's layout is unchanged.

The refresh and source facts are not touched. For the owner they derive from the panels, so they are already absent
when the list failed. For an editor or viewer they come from the dashboard panel-status route
(`useSharedDashboardMeta`, `deriveDashboardMetaFromStatus`), independent of the panel list. When that route answered,
they are determined facts, and the base requirement ("a fact the client cannot determine is omitted") keeps them:
a grantee whose list failed may read "View only · refreshed 9h ago · source · X". Hiding them would discard facts the
client does know.

## Risks / Trade-offs

- A refetch of the same dashboard that fails (`rejected` after a manual refresh) also clears `items`, so it also omits
  the count. Correct: the count is unknown then too.
- File length: `DashboardMetaRow.tsx` is 213 lines and `DashboardMetaFacts.tsx` 71; the change adds a few lines.
  New tests go in a new file if an existing test file would pass ~400 lines.

## Testing

A jest/RTL test renders `DashboardMetaRow` against a real store, dispatching `fetchPanels.pending` then
`fetchPanels.rejected` for the selected dashboard, and asserts no `/\d+ panels?/` text in the meta row and none in the
facts element's `title` (red on main). The viewer case resolves the panel-status fetch with items so the refresh fact
shows while the count stays absent. Red-first under the pre-commit hook (which runs the whole jest suite): the red run's
transcript (`red-run.txt`) is committed alone before any implementation file; the test file is committed with the fix
(repo precedent: panel-group-kind, fix-cramped-spacing-groups; CONTRIBUTING.md forbids `-n` for a real gate failure).
The same file proves the empty-success state still reads "0 panels", the loading state's rendering is unchanged
(as it is on main), and a failure-then-retry-success reads the new count. A mutation (dropping the prop, or the
`loadedDashboardId` scope) must turn a test red. A running-app check in both themes forces the panel list request to
fail (route interception in the Playwright MCP browser, or a stopped backend for that request) and screenshots the meta
row.
