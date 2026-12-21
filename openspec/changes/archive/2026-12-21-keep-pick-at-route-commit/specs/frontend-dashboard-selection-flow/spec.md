## ADDED Requirements

### Requirement: A pick is never undone by the route it replaces
A dashboard the user picks right after the URL changed to `/dashboards/A` SHALL stay the shown dashboard: the page's own
follow-up work for A SHALL NOT replace the pick with A. The pick SHALL add exactly one history entry, and the shown
dashboard SHALL NOT switch back to A on the way. This holds for the Dashboards list, the phone chip row, the phone title
sheet, the command palette and the dashboard tab strip.

#### Scenario: A pick at the moment the bare URL has become a dashboard URL
- **WHEN** `/dashboards` has just been replaced by `/dashboards/A` and the user picks C before the page has done its
  follow-up work for A
- **THEN** C is shown, the URL is `/dashboards/C`, and one Back returns to A

#### Scenario: A quick second pick
- **WHEN** a user on `/dashboards/A` picks B and then picks C at the moment B's page has rendered
- **THEN** C is shown, the URL is `/dashboards/C`, B is not shown again, and one Back returns to B
