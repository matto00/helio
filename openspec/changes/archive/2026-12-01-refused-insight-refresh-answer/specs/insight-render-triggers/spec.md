## MODIFIED Requirements

### Requirement: A manual refresh re-checks the requester's access when the render starts
A render started by `POST /api/outputs/:id/insight/refresh` (trigger `manual` or `pin`) SHALL, before it writes any
attempt row, charges any quota or sends anything to the model, confirm the requester is still the pipeline owner or an
`editor` grantee. When the check fails the render SHALL stop: no attempt row is written, no quota is charged and
nothing is sent. The request SHALL wait for this check before answering, and a refused check SHALL answer the refusal
the route gives that state at admission instead of `202`: `403` with the viewer refusal message when the requester is
now a `viewer` grantee, and the same `404` an unknown id gets when the requester has no grant or the pipeline no
longer exists. A request whose render was admitted by the check SHALL answer `202 {outputId, started: true}` and the
render SHALL proceed from that check with no further access check. A render that passed the check and reached the
model keeps its row. Renders started by a run, the daily schedule or the catch-up pass SHALL NOT be affected.

#### Scenario: Editor grant revoked between admission and render start
- **WHEN** an `editor` grantee posts a refresh, the request passes the admission check, and the grant is revoked
  before the render starts
- **THEN** the response is `404` with the same body an unknown id gets, no `output_insights` row is written for that
  render, the pipeline owner's usage counter is unchanged, and the model transport records zero sends

#### Scenario: Editor downgraded to viewer between admission and render start
- **WHEN** an `editor` grantee posts a refresh, the request passes the admission check, and the grant is downgraded
  to `viewer` before the render starts
- **THEN** the response is `403` with the viewer refusal message, no `output_insights` row is written, the pipeline
  owner's usage counter is unchanged, and the model transport records zero sends

#### Scenario: Owner and current editor are unaffected
- **WHEN** the owner, or an `editor` whose grant is unchanged, posts a refresh
- **THEN** the response is `202 {outputId, started: true}` and the render proceeds and records its attempt as before

#### Scenario: The render-start check itself fails
- **WHEN** the render-start access check cannot be completed (a database error)
- **THEN** the request answers an error, not `202`, and no render is started, no row is written and nothing is sent
