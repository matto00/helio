# ask-your-data Specification

## Purpose
Ask a free question of a dashboard or an Output and get a cited, validated answer, computed by a read-only tool loop
that re-checks the caller's scope on every tool call and is charged to the asker.

## Requirements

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

### Requirement: Request and response contract
The request body SHALL be `{question}`, `question` 1..2000 characters after trimming (else `400`). Every ask SHALL use
the server `CLAUDE_MODEL`; the body has no model field. The `200` response SHALL be `{answer, citations, citedOutputs,
pin}` and SHALL NOT contain any model id, token count or cost. Neither the question nor the answer SHALL be persisted.

#### Scenario: Empty question
- **WHEN** the body is `{"question": "   "}`
- **THEN** the response is `400`, and no charge or model call is made

#### Scenario: No billing fields
- **WHEN** any ask succeeds
- **THEN** the JSON has no key named `model`, `usage`, `inputTokens`, `outputTokens` or `costMicros` at any depth

### Requirement: Tier gate and billing
Each ask SHALL be charged to the asker through `ChatAccessService` before the first model call: `free` gets `403`
`TIER_FORBIDDEN`, `beta` adds the server default model's catalog weight to the shared daily counter (a full counter is the
existing limit error), `owner` is uncounted. A corrective retry inside the same ask SHALL NOT charge again.

#### Scenario: Beta ask on a Sonnet server default
- **WHEN** the server default is `claude-sonnet-5-5` and a beta user asks
- **THEN** the daily usage counter rises by 4

#### Scenario: Free tier
- **WHEN** a free-tier grantee asks
- **THEN** the response is `403` `TIER_FORBIDDEN` and no model call is made

### Requirement: Read-only tool loop
`AskDataService` SHALL call `ClaudeClient.sendWithTools` with `maxHops = 4`, `webSearch = false`, no temperature, and
only the tools `list_board_outputs`, `get_output_rows`, `get_output_history`, and `get_history_rows`; the last SHALL be
offered only when the caller holds a pipeline grant on at least one in-scope Output. No tool SHALL write, propose or
apply anything.

#### Scenario: Tool schema has no write tool
- **WHEN** the tool list for any ask is inspected
- **THEN** every tool name is one of the four read tools and none matches `propose`, `apply`, `create`, `update`,
  `delete`, `write`, `pin` or `web_search`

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

### Requirement: Cited, validated answers
Tool results SHALL carry L3 citation cells with ids unique across the whole loop, including tool calls that run
concurrently within one model response. The final answer SHALL pass
`InsightValidator` against every citation issued in the loop (at most 6 sentences, 1200 characters). A failing answer
gets one corrective turn naming the reasons; a second failure SHALL return `422` with code `ASK_UNGROUNDED` and no
answer text. The `reasons` in that `422` body SHALL name only the kind of each failure and SHALL NOT contain any digit
or any value quoted from the rejected answer; the corrective turn sent to the model MAY name the values. The response
`citations` SHALL list exactly the citations the answer uses.

Each model hop SHALL allow 4096 output tokens (thinking and text combined), clamped by the server's
`CLAUDE_MAX_TOKENS`. A hop that ends the tool loop (it carries no tool call) and stops with `stop_reason: max_tokens`
SHALL end the ask with `422` code `ASK_ANSWER_TRUNCATED` and no answer text, whether the hop carried only thinking or
partial text, on the first answer and on the corrective turn alike; it SHALL NOT surface as `502` and a truncated answer
SHALL NOT be returned. It is not retried. A hop that stops at `max_tokens` while carrying a tool call is outside this
rule: the loop continues as before, and every tool call is still scope-checked.

#### Scenario: Two history calls in one response
- **WHEN** one model response carries two `get_output_history` calls for different Outputs
- **THEN** their citation ids are disjoint and each id resolves to its own Output's value

#### Scenario: Revenue dip on the 14th
- **WHEN** the fake model asks for revenue history and answers "why did revenue dip on the 14th"
- **THEN** the answer cites the citation whose date is the 14th, and the response lists that citation

#### Scenario: Ungrounded reasons carry no values
- **WHEN** the fake model answers "Revenue fell 99 percent on 2026-11-30." twice with nothing cited
- **THEN** the response is `422` `ASK_UNGROUNDED`, and no entry of `reasons` contains a digit

#### Scenario: Thinking-only hop at the cap
- **WHEN** the fake model's hop returns only a thinking block with `stop_reason: max_tokens`
- **THEN** the response is `422` `ASK_ANSWER_TRUNCATED` with no answer text, not `502`

#### Scenario: Partial answer at the cap
- **WHEN** the fake model's hop returns a text block with `stop_reason: max_tokens`
- **THEN** the response is `422` `ASK_ANSWER_TRUNCATED` and does not contain that text

### Requirement: Pin hand-off without render
The response `pin` SHALL be non-null only when every cited Output is on one pipeline the caller can edit (owner or
editor grant); it SHALL carry that pipeline id, the node of the first cited Output, and a create body of kind
`insight` with `prompt` = the question, `reads.outputs` = the cited non-insight Output ids (at most 8), and
`refresh: "manual"`, and SHALL contain no answer text. The node SHALL be `nodeStepId` when the first cited Output is on
a step, else `rootId` = its root id; an Output with neither (a null root id, which the outputs table's CHECK makes
unreachable for a stored row) SHALL carry neither key, so the create route anchors the insight to the pipeline's root
as it does for any create without a node. Sending the body to `POST /api/pipelines/:id/outputs` SHALL create the
insight Output; creating it SHALL NOT trigger a render in this change; render-on-pin belongs to HEL-1743.

#### Scenario: Viewer gets no pin
- **WHEN** the asker holds only a viewer grant on the cited Outputs' pipeline
- **THEN** `pin` is `null`

#### Scenario: Root id distinct from the pipeline id
- **WHEN** the first cited Output is root-bound to a root whose id differs from the pipeline id
- **THEN** the pin's `rootId` is that root id, and sending the body to the real create route returns `201` with the
  insight bound to that root

#### Scenario: Output with no step and no root id
- **WHEN** the first cited Output has no step and no root id, on a single-root pipeline whose root id differs from the
  pipeline id
- **THEN** the pin's body carries neither `nodeStepId` nor `rootId`, and sending it to the real create route returns
  `201` with the insight bound to the pipeline's root

### Requirement: Ask error bodies have committed schemas
The `422` ASK_UNGROUNDED body of the ask routes SHALL be described by `schemas/ask/ask-ungrounded-response.schema.json`
(`{message, code: "ASK_UNGROUNDED", reasons: string[]}`). The `422`
ASK_ANSWER_TRUNCATED body SHALL be described by `schemas/ask/ask-truncated-response.schema.json` (`{message, code}`).
The `403` TIER_FORBIDDEN and `429` CHAT_LIMIT_REACHED bodies
SHALL be described by `schemas/ask/ask-tier-error-response.schema.json`. A backend seam spec SHALL assert that what the
real routes write for a 200 with pin, a 200 without pin, each 422 and a 403 equals the committed fixtures under
`shared-test-fixtures/ask/`, and that each validates against its schema. The client SHALL validate the same files.

#### Scenario: Server drift fails the seam
- **WHEN** the real route's 200 body gains, loses or renames a field
- **THEN** the seam spec fails, naming the fixture that no longer equals the route's output

### Requirement: Dashboard grantees ask under row-level security

A dashboard ask by a caller holding only a named grant on the dashboard SHALL be answered under the application's
non-BYPASSRLS database role exactly as under a superuser: the in-scope Outputs' rows and history reach the model only
through the scope-checked tool calls, a caller with no pipeline grant on any in-scope Output SHALL NOT be offered
`get_history_rows` and SHALL NOT receive any history payload row, and the response's `pin` SHALL be `null` unless the
caller can edit the one cited pipeline. A dashboard `editor` grant SHALL NOT by itself make `pin` non-null.

#### Scenario: Dashboard-only viewer under the app role

- **WHEN** a beta-tier dashboard-only viewer asks the dashboard on the non-BYPASSRLS app pool and the model reads an
  on-board Output's rows and history
- **THEN** the tool results carry that Output's data, the response is `200` with a grounded answer and `pin: null`, and
  `get_history_rows` is not among the offered tools

#### Scenario: Dashboard editor without a pipeline grant

- **WHEN** a beta-tier user holding an editor grant on the dashboard and no grant on the cited pipeline asks and the
  answer cites that pipeline's Outputs
- **THEN** the response is `200` with `pin: null`, equal to the committed no-pin fixture
