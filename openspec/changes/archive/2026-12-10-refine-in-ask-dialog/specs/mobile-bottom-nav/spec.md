## MODIFIED Requirements

### Requirement: Every one of the five current routes is escapable via the tab bar
The phone shell SHALL leave no route trapped. Connectors SHALL be reachable through the Data tab,
whose `/sources` and `/connectors` pages show a "Sources | Connectors" link row on the phone shell.
Usage (owners only), Settings, Getting started and Sign out SHALL be reachable through the Me tab's
menu, which replaces the phone header's avatar menu. The Assistant SHALL be reachable through the
header's "Open assistant" button, which the header shows on every route except `/chat` and the dashboard view; from
a dashboard the path is a tab to a non-dashboard route (e.g. Home), then "Open assistant". For non-free tiers the
overlay's "Browse all conversations" link reaches `/chat`, and for the free tier the overlay itself shows the same
request-access state `/chat` would. Content continues to scroll clear of the
floating bar and clearance stays in sync with bar geometry.

#### Scenario: Five tabs, no retired destinations
- **WHEN** the bottom tab bar renders on phone
- **THEN** exactly five tabs are shown, and none is Connectors, Assistant or Usage

#### Scenario: Connectors reachable via Data
- **WHEN** the user taps Data and then the "Connectors" link on the phone shell
- **THEN** the Connectors page opens and the Data tab stays current

#### Scenario: Usage reachable via Me for an owner only
- **WHEN** an owner opens the Me menu
- **THEN** it lists Settings, Usage, Getting started and Sign out; for a non-owner it lists the same
  without Usage

#### Scenario: No trapped route
- **WHEN** the user is on any authenticated route at phone width
- **THEN** every other top-level destination whose content the user's tier can use is reachable within two taps

#### Scenario: Assistant reachable on every tier
- **WHEN** a free-tier user taps "Open assistant"
- **THEN** the assistant overlay opens with its request-access state; and when a beta user does the same, the
  overlay's "Browse all conversations" link opens `/chat`

#### Scenario: Assistant reachable from a dashboard
- **WHEN** a beta user on the phone dashboard view, whose header has no "Open assistant", taps the Home tab, then
  "Open assistant", then "Browse all conversations"
- **THEN** `/chat` opens with the user's conversations listed

#### Scenario: Content scrolls clear of the floating bar
- **WHEN** a page's content is taller than the viewport
- **THEN** scrolling content never renders underneath the floating tab bar
