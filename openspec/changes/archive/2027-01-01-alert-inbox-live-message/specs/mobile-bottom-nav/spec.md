## MODIFIED Requirements

### Requirement: Bottom tab bar provides section navigation on phone

The frontend SHALL render a bottom tab bar (`shared/chrome/BottomNav`) in the phone layout with exactly five tabs, in
order: Home (`/home`), Dashboards (`/dashboards`), Data (`/sources`), Pipelines (`/pipelines`) and Me (a menu, not a
route). The phone tab list SHALL be derived in `shared/chrome/navDestinations.ts` from the same shared destination
definitions the desktop rail uses, so route paths and active-state logic cannot drift; the desktop rail's own
destinations are unchanged. Each tab SHALL carry an accessible name equal to its label, to which Me adds the number of
unread alerts when there are any, in the computed accessibility tree. The active tab SHALL show its label visibly
beside its icon, in full-strength `--app-text` ink, sized to its content rather than filling the bar; inactive tabs
SHALL show the icon only and are evenly spaced across the remaining width. Me SHALL be a menu button whose active
state is exposed as `aria-current="true"`. Exactly one tab SHALL be current on any route that belongs to a tab: Home
on `/home`; Dashboards on the dashboard view; Data on `/sources` and `/connectors` and their sub-routes; Pipelines on
`/pipelines` and its sub-routes; Me on `/alerts`, `/settings` and `/admin/usage`. No tab is current on routes that
belong to none of them (for example `/chat`).

#### Scenario: Tab bar visible on phone

- **WHEN** the app shell renders in the phone layout on any protected route
- **THEN** the bottom tab bar is visible with exactly five tabs: Home, Dashboards, Data, Pipelines, Me

#### Scenario: Every tab exposes its full accessible name

- **WHEN** the computed accessibility tree is inspected for the tab bar at phone width
- **THEN** each tab exposes its label as its accessible name (Me: "Me, 3 unread alerts" with three unread), verified
  from the computed tree, and a collapsed (inactive) label adds nothing to that name

#### Scenario: Tab navigates and reflects active section

- **WHEN** the user taps a route tab
- **THEN** the router navigates to that section and only that tab renders in the active state, with its label visible

#### Scenario: Data is current on Connectors

- **WHEN** the user is on `/connectors` at phone width
- **THEN** the Data tab is the only current tab

#### Scenario: Hidden at desktop widths

- **WHEN** the viewport is above the phone layout
- **THEN** the bottom tab bar is not visible and the desktop rail behaves exactly as before

### Requirement: Every one of the five current routes is escapable via the tab bar

The phone shell SHALL leave no route trapped. Connectors SHALL be reachable through the Data tab, whose `/sources` and
`/connectors` pages show a "Sources | Connectors" link row on the phone shell. Alerts, Usage (owners only), Settings,
Getting started and Sign out SHALL be reachable through the Me tab's menu, which replaces the phone header's avatar
menu. The Assistant SHALL be reachable through the header's "Open assistant" button, which the header shows on every
route except `/chat` and the dashboard view; from a dashboard the path is a tab to a non-dashboard route (e.g. Home),
then "Open assistant". For non-free tiers the overlay's "Browse all conversations" link reaches `/chat`, and for the
free tier the overlay itself shows the same request-access state `/chat` would. Content continues to scroll clear of
the floating bar and clearance stays in sync with bar geometry.

#### Scenario: Five tabs, no retired destinations

- **WHEN** the bottom tab bar renders on phone
- **THEN** exactly five tabs are shown, and none is Connectors, Assistant or Usage

#### Scenario: Connectors reachable via Data

- **WHEN** the user taps Data and then the "Connectors" link on the phone shell
- **THEN** the Connectors page opens and the Data tab stays current

#### Scenario: Usage reachable via Me for an owner only

- **WHEN** an owner opens the Me menu
- **THEN** it lists Alerts, Settings, Usage, Getting started and Sign out; for a non-owner it lists the same without
  Usage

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

#### Scenario: Unread alerts on the phone

- **WHEN** three alerts are unread at phone width
- **THEN** the Me tab shows "3", its accessible name is "Me, 3 unread alerts", its menu's first entry "Alerts" opens
  `/alerts`, and the Me tab is current there
