## ADDED Requirements

### Requirement: Panel ask title names the panel
The panel ask drawer (desktop) and sheet (at or below 768 px) SHALL be titled `Ask about "<panel title>"`, using the
panel's current title from the loaded panels, and the dialog's accessible name SHALL be that same full string. When the
panel's title is blank after trimming, or the panel is not among the loaded panels, the title SHALL be
"Ask about this panel". A title too long for the header SHALL be shortened visually only, to at most two lines ending
in an ellipsis, with the full text kept in the DOM, in the heading's tooltip and in the accessible name. The entry
points (the ⋮ menu item and the detail modal button) SHALL keep the label "Ask about this panel".

#### Scenario: Titled panel
- **WHEN** a user opens the ask for a panel titled "Revenue by month"
- **THEN** the drawer's heading reads `Ask about "Revenue by month"` and the dialog's accessible name is the same

#### Scenario: Long title
- **WHEN** a user opens the ask for a panel with a 160-character title, at desktop width or at 390 px
- **THEN** the heading occupies at most two lines, the dialog is no wider than without it, and the full title is in
  the DOM and the accessible name

#### Scenario: Untitled or unknown panel
- **WHEN** the panel's title is blank or the panel is not among the loaded panels
- **THEN** the heading and accessible name are "Ask about this panel"

#### Scenario: Renamed while open
- **WHEN** the panel is renamed while its ask drawer is open
- **THEN** the heading shows the new title
