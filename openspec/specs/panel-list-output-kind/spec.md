# panel-list-output-kind Specification

## Purpose
The dashboard panel list tells a client which kind of Output each live Output panel shows, so a compact preview can
hint at the content without reading every Output.

## Requirements

### Requirement: Panel list carries each live Output panel's kind

`GET /api/dashboards/:id/panels` SHALL include `outputKind` on every `output` panel whose bound Output is live (not
`outputAccess: "removed"`) and resolvable, with the value being that Output's kind (`table`, `metric`, `chart`,
`collection`, `timeline`, `markdown` or `insight`). `outputKind` SHALL be omitted on every other panel type, on a
`removed` Output panel, on an Output panel with no bound Output, and on an Output panel whose Output cannot be read.
It is a read-time hint only: it SHALL NOT be persisted, SHALL be ignored on panel create, update and batch update,
and SHALL NOT appear on any other route's panel responses.

#### Scenario: Owner reads the kinds
- **WHEN** the owner reads the panel list of a dashboard with a `metric` Output panel, a `table` Output panel and a
  text panel
- **THEN** the metric panel carries `outputKind: "metric"`, the table panel `outputKind: "table"`, and the text panel
  carries no `outputKind`

#### Scenario: Removed Output panel carries no kind
- **WHEN** an Output panel is listed with `outputAccess: "removed"`
- **THEN** it carries no `outputKind`

#### Scenario: A write ignores the field
- **WHEN** a client sends `outputKind` in a panel update body
- **THEN** nothing is stored and the next panel-list read reports the Output's real kind

### Requirement: The kind is a display hint for every admitted caller and discloses nothing else

The panel list SHALL expose `outputKind` to every caller the route already admits (owner, editor and viewer grantees,
public viewers and share-token viewers), under the unchanged access rule (a caller the route does not admit gets the
same `404` as before). Adding `outputKind` SHALL NOT add any other Output, pipeline or owner field to the response:
no Output name, Output id outside the panel's existing `config.outputId`, pipeline id or owner id for a caller that
does not already receive it.

#### Scenario: Share-token viewer sees the kind and nothing more
- **WHEN** an anonymous viewer reads the panel list of a dashboard through a share token
- **THEN** each live Output panel carries `outputKind`, and the response's set of keys per panel is exactly the
  pre-change set plus `outputKind`

#### Scenario: Stranger still refused
- **WHEN** a signed-in user with no grant reads the panel list of a private dashboard
- **THEN** the response is `404`, as before

### Requirement: The kind adds no request and no per-panel database statement

Serving `outputKind` SHALL add no HTTP request to any client, and the panel-list read SHALL execute no more database
statements than before the change for the same dashboard, regardless of how many Output panels it has.

#### Scenario: Many Output panels
- **WHEN** the panel list of a dashboard with twelve Output panels is read
- **THEN** the number of SQL statements the read executes is no greater than on the base commit for the same dashboard
