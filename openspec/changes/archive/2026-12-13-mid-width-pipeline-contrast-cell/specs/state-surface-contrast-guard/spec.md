## ADDED Requirements

### Requirement: The guard measures the pipeline detail's mid-width disclosure layout
The state-surface contrast guard SHALL measure hover and focus states on the pipeline detail page at one desktop
viewport width at which the steps column renders its regular (non-compact) row layout AND the live Output renders as
a disclosure (`data-live-layout="disclosure"`, below the three-column layout), in both themes, with a hover-capable
pointer. The width SHALL lie inside a measured interval of desktop viewport widths with that layout, with margin from
both ends of the interval. The cell SHALL fail if that layout did not apply, naming the steps column's content-box
width and the live layout value, and SHALL fail if the Output disclosure toggle was not among the elements it
measured. The cell SHALL load the page by waiting on the application's boot signal, not a fixed delay. After
measuring the page as loaded (Output disclosure collapsed), the cell SHALL open the Output disclosure and measure the
opened Output section as a further pass in which every interactive element of that section is covered, and SHALL fail
if the disclosure's output-pane resize handle was not among the elements measured in that pass. The cell SHALL also
fail, naming the element counts, if opening the disclosure changed the interactive elements outside that section, so
that the section-scoped pass can never silently miss a control.

#### Scenario: An invisible hover on a control that renders only while the disclosure is open fails
- **WHEN** the disclosure output-pane resize handle's hover is set so it paints its backdrop
- **THEN** the mid-width cell fails in at least one theme in its open-disclosure pass, naming that handle

#### Scenario: An invisible hover on the Output disclosure toggle fails at the mid width
- **WHEN** the `.live-output__toggle` hover rule is removed, so its hover paints no background over its backdrop
- **THEN** the mid-width cell fails in at least one theme, naming that toggle

#### Scenario: The unmutated application passes the mid-width cell
- **WHEN** the guard runs against the application as merged
- **THEN** the mid-width cell passes in both themes

#### Scenario: A layout change that leaves the mid-width band fails loudly
- **WHEN** the pipeline detail at the cell's width renders the compact spine rows or the three-column layout
- **THEN** the mid-width cell fails, naming the steps column's content-box width and the live layout value

## MODIFIED Requirements

### Requirement: The guard measures the redesign's narrow layouts
The state-surface contrast guard SHALL measure hover and focus states at viewport widths of 1440, 1100, 768 and
390 px, plus the compact-spine width defined by "The guard measures the pipeline detail's compact spine layout" and
the mid width defined by "The guard measures the pipeline detail's mid-width disclosure layout", in both themes, on
the routes whose rendered layout differs at those widths (at 1100 px the home and connectors pages; at 768 and 390 px
the pipeline detail, dashboards, home and connectors pages; at the compact-spine width and at the mid width the
pipeline detail page), including the chrome that renders only at those widths (phone command bar, phone section
title, phone section links, dashboard chip row, bottom navigation tabs). The only hover exemption at narrow widths is
the glass bottom-navigation tab, whose hover design is deferred to a follow-up; its focus state SHALL still be
measured. An element is stamped only once it is visible and enabled, so a cell SHALL wait for its route's
asynchronously enabled controls before stamping.

Narrow-width measurement SHALL use a hover-capable pointer, because hover styles are only applied where the primary
pointer can hover; layouts SHALL be selected by viewport width. Every visible, enabled interactive element in a
narrow cell's rendered document SHALL be covered by one of that cell's views, or the cell SHALL fail naming the
uncovered element.

#### Scenario: A reintroduced invisible hover on the spine card fails at narrow widths
- **WHEN** the spine card's source-sample refresh button hover is reverted to the shared ghost hover that measured
  1.03:1 against the card in dark theme
- **THEN** the guard fails at 768 px and at 390 px, naming that button and its ratio

#### Scenario: A phone-only control with an invisible hover fails at 390
- **WHEN** a control that renders only in the phone shell, and has a hover rule, has its hover background set equal
  to its backdrop
- **THEN** the guard fails at 390 px, naming that control

#### Scenario: Phone-only controls show a hover a mouse user can see
- **WHEN** a hover-capable pointer hovers any control that renders only at 768 or 390 px other than a bottom
  navigation tab (including an active or inactive dashboard chip or phone section link, and the phone section title),
  in either theme
- **THEN** its hover background differs from its backdrop by at least the guard's threshold

#### Scenario: The unmutated application passes at every width
- **WHEN** the guard runs against the application as merged
- **THEN** every narrow-width cell passes in both themes

#### Scenario: An uncovered narrow-only control fails loudly
- **WHEN** a narrow cell's rendered document contains a visible interactive element that none of its views covers
- **THEN** the cell fails, naming the element
