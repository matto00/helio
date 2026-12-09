## MODIFIED Requirements

### Requirement: /sources route renders SourcesPage
The frontend SHALL register a `/sources` route via React Router that renders `SourcesPage`. The `/dashboards` route renders the dashboard panel view and `/home` renders the Home page. Navigation between routes is provided by `NavLink` components in the app sidebar with `aria-label="Main navigation"`. The sidebar SHALL include nav links for Dashboards (`/dashboards`), Data Sources (`/sources`), and Data Pipelines (`/pipelines`).

#### Scenario: Navigating to /sources shows SourcesPage
- **WHEN** the user navigates to `/sources`
- **THEN** `SourcesPage` is rendered and the page is named "Data Sources" by the shell's visually hidden heading (the page draws no visible title of its own)

#### Scenario: Navigating to / shows dashboard view
- **WHEN** the user is on `/sources` and clicks the Dashboards nav link
- **THEN** the panel list and dashboard controls are visible

#### Scenario: Navigating to /pipelines shows PipelinesPage
- **WHEN** the user clicks the "Data Pipelines" nav link in the sidebar
- **THEN** `PipelinesPage` is rendered
