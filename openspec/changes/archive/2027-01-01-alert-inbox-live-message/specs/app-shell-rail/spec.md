## MODIFIED Requirements

### Requirement: Icon rail is always visible above the 768 breakpoint

At viewport widths above 768px (the phone layout applies under the existing `max-width: 768px` query, so 768px itself
stays a phone layout, as every page stylesheet already treats it) the shell SHALL render a 56px icon rail containing,
in order, Home, Dashboards, Data Sources, Data Pipelines, Connectors and Assistant, with Alerts, Settings and the
user's avatar menu at its foot. Every rail item SHALL be a link or button with an accessible name and a `title`
tooltip. The Alerts item SHALL show the number of unread alerts when there are any, in a neutral colour and in its
accessible name. The rail SHALL remain rendered and operable when the context list is collapsed. At 768px and below
the rail SHALL NOT render.

#### Scenario: Every section is one click away with the list collapsed

- **WHEN** the context list is collapsed at a 1280px or an 820px viewport
- **THEN** each of Home, Dashboards, Data Sources, Data Pipelines, Connectors, Assistant, Alerts and Settings is a
  single visible rail control that navigates to its route on one click

#### Scenario: Rail is absent on phones

- **WHEN** the viewport is 390px or 768px wide
- **THEN** no rail renders and the glass bottom nav renders, with Home added as its first tab (see
  `nav-section-registry`)

#### Scenario: Unread alerts on the rail

- **WHEN** three alerts are unread
- **THEN** the Alerts item shows "3" and its accessible name is "Alerts, 3 unread"; with none unread it shows no
  number
