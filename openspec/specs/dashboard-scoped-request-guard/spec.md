# dashboard-scoped-request-guard Specification

## Purpose
Guarantee that the web client's dashboard-scoped API calls (`/api/dashboards/:id...`) never go out without a real
dashboard id, and that a refused id leaves the interface in a handled state.

## Requirements

### Requirement: A missing dashboard id is refused before the network

Every dashboard-scoped service call in the web client SHALL refuse a dashboard id that is `undefined`, `null`, empty, or
the string `"undefined"` or `"null"`, and SHALL send no HTTP request for it.

#### Scenario: A service call with a missing id

- **WHEN** a dashboard-scoped service function is called with a missing dashboard id
- **THEN** it rejects with an error naming the missing dashboard id
- **AND** no HTTP request is sent

#### Scenario: A service call with a real id

- **WHEN** the same function is called with a real dashboard id
- **THEN** it sends the same request path as before this guard existed

### Requirement: A refused id never leaves the interface loading

A missing dashboard id SHALL NOT become the selected dashboard, and a refused panel-list fetch SHALL be reported on the
console and SHALL NOT leave the panel area showing a loading skeleton indefinitely.

#### Scenario: A response without a dashboard id

- **WHEN** a create, duplicate or import response carries no dashboard id
- **THEN** no dashboard is selected and no panel-list request is sent
- **AND** the panel area shows a handled state, not a loading skeleton

#### Scenario: A panel-list fetch with a missing id

- **WHEN** the panel-list fetch is asked for a missing dashboard id
- **THEN** no request is sent, the panels already held are unchanged, and a console error names the missing id

### Requirement: Dashboard-scoped request paths are built in one place

A static check SHALL fail when web-client source (tests excluded) builds an `/api/dashboards/${...}` template outside the
shared builder, including as the URL argument of an `httpClient` request.

#### Scenario: A new raw template literal is rejected

- **WHEN** a source file passes a raw `/api/dashboards/${id}/panels` template to `httpClient.get`
- **THEN** the lint check reports it
