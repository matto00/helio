## ADDED Requirements

### Requirement: Dashboard and panel ids a caller chooses follow the name limit

The limit on caller-chosen names (at most 8 different names with one hash code) SHALL also cover, each as one
collection per request: the ids of a dashboard import (panel ids, layout item ids of every breakpoint and group member
ids together), the item ids of a dashboard layout write or layout repair (as stored, so without surrounding spaces, all breakpoints
together), and the ids of one panel's output controls.
A request over the limit SHALL be answered `400` with that route's usual error body, SHALL store nothing, and its message
SHALL NOT contain any of the ids.

#### Scenario: An import over the limit
- **WHEN** a client imports a snapshot whose ids are over the limit
- **THEN** the response is `400`, nothing is stored, and the message quotes none of the ids

#### Scenario: An import at the limit
- **WHEN** a client imports a valid snapshot whose ids are exactly at the limit
- **THEN** the dashboard is created as before

#### Scenario: A layout write over the limit
- **WHEN** a client sends a layout whose item ids are over the limit to the layout write or layout repair route
- **THEN** the response is `400` and the stored layout is unchanged
