## MODIFIED Requirements

### Requirement: Selection headers label an empty value "(blank)"
The cross-filter indicator ("Filtered by <field> = <value>"), the Inspect header ("Showing rows for <field>:
<value>") and the Inspect "Filter by <field> = <value>" button SHALL display "(blank)" when the selection
value is the empty string, and the value unchanged otherwise.

#### Scenario: Indicator shows (blank)
- **WHEN** the dashboard is cross-filtered on `team` with value `""`
- **THEN** the indicator reads `Filtered by team = (blank)`

#### Scenario: Inspect header shows (blank)
- **WHEN** Inspect opens for a selection `{dimension: "team", value: ""}`
- **THEN** its header reads `Showing rows for team: (blank)` and its button reads `Filter by team = (blank)`
