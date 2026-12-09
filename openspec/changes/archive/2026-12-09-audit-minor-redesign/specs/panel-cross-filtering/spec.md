## MODIFIED Requirements

### Requirement: An explicit Inspect-view action sets a dashboard-scoped cross-filter
The Inspect view (chart-drilldown-inspect) SHALL offer an action, alongside its existing
clear/return control, that sets a single dashboard-scoped active cross-filter from the Inspect
view's current selection (`dimension`, `value`, and the originating panel id), and closes the
Inspect view. A chart element click alone SHALL NOT set or change the active cross-filter — it
SHALL continue to only open the Inspect view (chart-drilldown-inspect, unchanged). Activating the
action while viewing a different selection than any currently active cross-filter SHALL replace
the active cross-filter, not combine with it. Activating the action again for the identical
selection SHALL leave the active cross-filter unchanged (idempotent, not a toggle).

#### Scenario: Opening Inspect and clicking the filter action sets the dashboard's cross-filter
- **WHEN** the user opens the Inspect view for a selection mapped to column "quarter", category
  "Q1", and activates its "Filter by quarter = Q1" action
- **THEN** the dashboard's active cross-filter becomes `dimension: "quarter", value: "Q1"`
- **AND** the Inspect view closes

#### Scenario: A chart click alone does not set a cross-filter
- **WHEN** the user clicks a chart element
- **THEN** the Inspect view opens (chart-drilldown-inspect, unchanged) and no cross-filter is set
  or changed

#### Scenario: Activating the filter action for a different selection replaces the cross-filter
- **WHEN** a cross-filter is active and the user activates the filter action for a different
  Inspect selection
- **THEN** the active cross-filter is replaced by the new selection, not combined with the
  previous one

#### Scenario: Re-activating the filter action for the identical selection is a no-op
- **WHEN** the active cross-filter already matches the Inspect view's current selection and the
  user activates the filter action again
- **THEN** the active cross-filter is unchanged

#### Scenario: The filter action is reachable by keyboard
- **WHEN** a keyboard user opens Inspect via the panel's `ActionsMenu` "Inspect" entry
- **THEN** the filter action is reachable and operable without a pointer
