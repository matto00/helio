# table-scroller-containment Specification

## Purpose
Keeps a wide table's horizontal overflow inside the table's own scroller, so the app's page body never scrolls
sideways because of a table, at any viewport width, and keeps every table scroller under one regression guard.

## Requirements

### Requirement: A table's overflow stays inside its own scroller

Every element that gives a table its own horizontal scroll region SHALL contain that table's overflow, including any
absolutely positioned descendant, so that the page's scrolling element (`main.app-content`) has no horizontal overflow
caused by the table. This SHALL hold at phone widths (375, 390 and 430 px) with realistically wide content (long item
names, every column shown), in both light and dark themes.

#### Scenario: A wide pipelines list on a phone

- **WHEN** a user with pipelines whose names are much wider than the viewport opens the pipelines list at 375, 390 or
  430 px
- **THEN** the table scrolls sideways inside its own scroller
- **AND** `main.app-content` `scrollWidth` equals its `clientWidth`

#### Scenario: The sources and connectors lists on a phone

- **WHEN** the same is done on the sources list and the connectors list
- **THEN** `main.app-content` `scrollWidth` equals its `clientWidth` on each

#### Scenario: Other table scrollers

- **WHEN** a data grid, a table in an assistant message, or a table in the add-source dialog is wider than the space
  it is shown in
- **THEN** it scrolls inside its own scroller and does not widen the page body or the surface that hosts it

### Requirement: Every table scroller is guarded

The project SHALL have an automated check that fails when any table scroller lacks the containment above, including a
table scroller added later that is not yet known to the check. The check SHALL be shown to fail when the containment is
removed from any one covered scroller.

#### Scenario: Containment removed from one list table

- **WHEN** the containment rule is removed from the pipelines, sources or connectors list scroller
- **THEN** the automated check fails and names that scroller

#### Scenario: A new table scroller without containment

- **WHEN** a stylesheet adds a new horizontal scroller and it is neither declared a table scroller with containment
  nor declared a non-table scroller with a reason
- **THEN** the automated check fails and names the new rule
