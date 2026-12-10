## MODIFIED Requirements

### Requirement: Ask routes and access
The backend SHALL serve `POST /api/dashboards/:id/ask`, `POST /api/dashboards/:id/panels/:panelId/ask` and
`POST /api/outputs/:id/ask` on the authenticated route tree only. The dashboard route and the panel route SHALL admit
only the dashboard's owner or a user holding an explicit editor or viewer grant row on it; a public-viewer grant or a
share token SHALL NOT admit a caller, and a caller without access SHALL get the same `404` as an unknown id. The panel
route SHALL additionally require that the panel is on that dashboard and is an Output panel bound to a live Output;
otherwise it SHALL answer the same `404` body an unknown dashboard id gets. The Output route SHALL admit only a caller
whom the explicit-SQL pipeline check (`OutputReadAccess.readablePipelineId`) admits, else `404`; no access decision SHALL
rest on RLS alone. The tier gate, the single charge, the error bodies and the pin rule SHALL be the same for all three
routes.

#### Scenario: Unauthenticated caller
- **WHEN** a request without a session or token posts to any ask route
- **THEN** it is rejected `401` and no model call is made

#### Scenario: Output route stranger
- **WHEN** a signed-in user with no grant on the Output's pipeline asks that Output
- **THEN** the response is `404` and no model call or charge is made

#### Scenario: Public dashboard, signed-in stranger
- **WHEN** a signed-in user with no grant asks a dashboard, or a panel of a dashboard, that has a public viewer grant,
  with or without `?token=`
- **THEN** the response is `404` and no model call or charge is made

#### Scenario: Dashboard-only grantee asks a panel
- **WHEN** a beta user holding only a viewer grant on a dashboard (no grant on the pipeline) asks one of its Output panels
- **THEN** the response is `200` with an answer grounded on that panel's Output

#### Scenario: Panel that does not qualify
- **WHEN** a grantee posts to the panel route with a markdown, image or form panel id, a panel of another dashboard, an
  unknown panel id, or an Output panel whose Output was removed
- **THEN** the response is the same `404` body an unknown dashboard id gets, and no model call or charge is made

### Requirement: Scope re-checked on every tool call
Every tool call SHALL resolve its scope from the database at call time and never trust a model-supplied id. On the
dashboard path an Output is in scope only while a panel of that dashboard binds it; on the panel path the only Output in
scope SHALL be the one that panel binds, and only while that panel is on the dashboard and binds it. On both paths rows
SHALL be read through the panel-scoped row path (filter gated to a binding panel's controls; on the panel path, only
that panel's controls), history point ids SHALL be returned only to a caller holding a pipeline grant on that Output,
and `get_history_rows` SHALL require that grant on every call. An out-of-scope id SHALL return an error tool result (not
found / not allowed), never data.

#### Scenario: Dashboard-only viewer reaches for an off-board Output
- **WHEN** a dashboard viewer with no pipeline grant asks and the model calls `get_output_rows` with the id of an
  Output on the same pipeline that no panel of the board binds
- **THEN** the tool result is an error and contains no row of that Output

#### Scenario: Panel ask reaches for another panel's Output
- **WHEN** a user asks panel A and the model calls `get_output_rows` with the id of an Output bound by panel B of the
  same dashboard
- **THEN** the tool result is an error and contains no row of that Output, and `list_board_outputs` lists only panel
  A's Output

#### Scenario: Access removed between hops
- **WHEN** the panel binding an Output is removed after hop 1 and the model calls `get_output_rows` for it in hop 2
- **THEN** the hop-2 tool result is an error with no rows

#### Scenario: Filter through one of several panels
- **WHEN** two panels bind the same Output and only the second offers the filtered column as a control
- **THEN** a dashboard ask's `get_output_rows` with that filter returns rows through the second panel, and a panel ask
  from the first panel with that filter gets an error result

#### Scenario: Dashboard-only viewer reaches for a payload row
- **WHEN** the same viewer's model calls `get_history_rows` with a real point id of an on-board Output
- **THEN** the tool result is an error and contains no payload row
