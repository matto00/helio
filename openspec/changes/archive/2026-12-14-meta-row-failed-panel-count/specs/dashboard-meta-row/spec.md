## MODIFIED Requirements

### Requirement: The meta row states panel count, last refresh and sources
The meta row SHALL show the number of panels on the dashboard ("1 panel" / "N panels"). When the selected dashboard's panel list request has failed, the meta row SHALL NOT show a panel count, in its visible text or its tooltip; the failure remains reported by the panel area's error banner and the meta row SHALL NOT add a second failure message. A dashboard whose panel list loaded successfully with no panels SHALL still read "0 panels". It SHALL show the most recent run time among the pipelines feeding the dashboard's output panels as relative time ("refreshed 9h ago"), with the absolute time available to pointer and assistive technology, preceded by a success-intent dot when that run succeeded, or as "last run failed 9h ago" with a danger-intent dot when it failed, or "not refreshed yet" when no feeding pipeline has run. It SHALL show the distinct data-source names of those pipelines ("source · A", "sources · A, B", "sources · A, B +N"). A fact the client cannot determine (no output panels, pipelines the viewer cannot read, or a panel count whose list failed to load) SHALL be omitted, never shown with a made-up value. The facts SHALL update when the client's pipeline run state changes, without a page reload.

#### Scenario: Dashboard fed by one succeeded pipeline
- **WHEN** a dashboard has 4 panels whose Outputs come from one pipeline rooted on source "Sales CSV", last run succeeded 9 hours ago
- **THEN** the meta row reads "4 panels", a success dot with "refreshed 9h ago", and "source · Sales CSV"

#### Scenario: Most recent run failed
- **WHEN** the most recent run among the feeding pipelines failed
- **THEN** the refresh item reads "last run failed <relative time>" with a danger-intent dot

#### Scenario: No output panels
- **WHEN** a dashboard has only text and markdown panels
- **THEN** the meta row shows the panel count and omits the refresh and source items

#### Scenario: A run completes while the dashboard is open
- **WHEN** a feeding pipeline's run completes and the client's pipeline state is updated
- **THEN** the refresh item shows the new time without a reload

#### Scenario: Panel list request fails
- **WHEN** the selected dashboard's panel list request fails
- **THEN** the meta row shows no "N panels" text, and its facts tooltip names no panel count

#### Scenario: Panel list fails for a grantee whose panel status loaded
- **WHEN** a viewer's panel list request fails and the dashboard panel-status route answered with a run
- **THEN** the meta row shows "View only" and the refresh fact, and no panel count

#### Scenario: Panel list loads empty
- **WHEN** the selected dashboard's panel list loads successfully with no panels
- **THEN** the meta row reads "0 panels"

#### Scenario: Retry after a failure succeeds
- **WHEN** the panel list failed and a retry then loads 3 panels
- **THEN** the meta row reads "3 panels"
