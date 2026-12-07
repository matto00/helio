## MODIFIED Requirements

### Requirement: Dashboard list carries a pipeline-fed flag
Each dashboard returned by `GET /api/dashboards` SHALL carry a boolean `hasPipelineFedPanels`, true exactly when the
dashboard has at least one output panel whose bound Output id is non-empty AND whose bound Output is live on that
dashboard under the HEL-1863 creator-standing predicate (the Output's creator owns the dashboard or holds an `editor`
grant on it, and owns the Output's pipeline or holds an `editor` grant on it; a `viewer` or public grant never
counts), and false otherwise (no panels, only markdown/form/other non-output panels, or only output panels whose
Output is not live, i.e. panels the panel list reports as `outputAccess: "removed"`). The flag SHALL be computed for
the whole page in a bounded number of queries, independent of the page size, and SHALL NOT add a statement to the
list request beyond the one it already ran. The dashboard JSON Schema SHALL declare the field; other single-dashboard
responses MAY omit it, and a client SHALL NOT drop a previously-known value when a response omits it.

#### Scenario: Pipeline-fed and markdown-only dashboards in one list
- **WHEN** a user owning one dashboard with a bound output panel and one with only markdown panels lists dashboards
- **THEN** the first item has `hasPipelineFedPanels: true` and the second `hasPipelineFedPanels: false`

#### Scenario: Every Output panel is removed
- **WHEN** a dashboard's only output panels are bound to Outputs whose creator has lost edit standing on the
  dashboard or on the Output's pipeline (so the panel list marks each `outputAccess: "removed"`)
- **THEN** that dashboard's `hasPipelineFedPanels` is `false`, for its owner and for a named grantee alike

#### Scenario: One live Output panel beside a removed one
- **WHEN** a dashboard has one output panel whose Output is live and one whose Output is removed
- **THEN** that dashboard's `hasPipelineFedPanels` is `true`

#### Scenario: A named grantee lists a dashboard whose Output is live
- **WHEN** a named `viewer` grantee lists dashboards including shared ones, and a shared dashboard has an output
  panel whose Output is live (created by the dashboard and pipeline owner)
- **THEN** that dashboard's `hasPipelineFedPanels` is `true`

#### Scenario: A rename response omits the flag
- **WHEN** the client renames a pipeline-fed dashboard and the response has no `hasPipelineFedPanels`
- **THEN** the client still treats the dashboard as pipeline-fed

#### Scenario: The flag follows in-session panel changes
- **WHEN** a phone user adds the first bound output panel to a markdown-only dashboard, switches away, and switches
  back with a slow panels fetch
- **THEN** the slot is reserved during that dashboard's skeleton
