# assistant-tool-step-sentences Specification

## Purpose
How the assistant chat presents each tool step and refers to workspace objects: one plain sentence built from names,
the full input and result behind a Details toggle, and replies that name objects instead of printing their ids.

## Requirements

### Requirement: Each tool step reads as one plain sentence with object names
The assistant chat SHALL render every `tool_use` (and every persisted `web_search` `server_tool_use`) as one plain
sentence describing what was done, using object names resolved from the step's own result, from other tool results in
the same conversation, or from loaded workspace state, in that order. Every tool the assistant can call (`find`,
`get_resource`, `test_connection`, `propose_dashboard`, `propose_pipeline`, `propose_combined`, `propose_patch_set`,
`web_search`) SHALL have its own sentence; any other tool name SHALL get a generic sentence. A failed step SHALL read
as a failure and a step with no result as cut short.

#### Scenario: A looked-up dashboard is named
- **WHEN** a `get_resource` step for a dashboard has a result whose `name` is "Sales overview"
- **THEN** the step reads "Looked up the Sales overview dashboard"

#### Scenario: A dashboard proposal is counted
- **WHEN** a `propose_dashboard` step proposes the "Orders overview" dashboard with 4 panels
- **THEN** the step reads "Drafted a proposal for the Orders overview dashboard with 4 panels"

#### Scenario: A web search is shown
- **WHEN** the transcript holds a `server_tool_use` named `web_search` with query "nba standings api"
- **THEN** a step reads `Searched the web for "nba standings api"`

#### Scenario: An unknown tool gets a safe sentence
- **WHEN** a step names a tool the client does not know
- **THEN** it reads as a generic "Used the … tool" sentence that contains no id from its input or result

### Requirement: No raw id appears in a tool step's default view
The default (collapsed) view of a tool step SHALL contain no id from the step's input or result. When no name can be
resolved, the step SHALL use the object's type phrase ("a dashboard", "an Output"). A `test_connection` step SHALL
never show a SQL host, user or database. Secret values SHALL never be shown, in the default view or in Details: keys
in the backend's `SecretRedaction` set (matched ignoring case, `-` and `_`), every value under an `auth` object, and
`headers`/`queryParams` entries whose names look secret (contain `key`, `token`, `secret` or `auth`).

#### Scenario: An unnamed resource falls back to its type
- **WHEN** a `get_resource` step for a dashboard failed and no name for its id is known anywhere
- **THEN** the step reads "Couldn't look up a dashboard" and its text contains no part of the id

#### Scenario: A SQL connection test never shows the password
- **WHEN** a `test_connection` step's input carries a SQL `password`
- **THEN** neither the default view nor the opened Details contain the password value

#### Scenario: A REST API key header is redacted
- **WHEN** a `test_connection` step's REST input has an `X-API-Key` header and an `auth.value`
- **THEN** opened Details show `***` in place of both values

### Requirement: The full input and result are one tap away behind Details
Each tool step SHALL offer one Details toggle: a native button with `aria-expanded` and `aria-controls`, operable by
keyboard, with a 44px touch target and a `:focus-visible` ring. Opening it SHALL show the full input and the full
result (pretty-printed when JSON), each labelled; a cut-short step shows its input only.

#### Scenario: Details opens by keyboard
- **WHEN** the user focuses a step's Details button and presses Enter
- **THEN** `aria-expanded` becomes `true` and the controlled region shows the labelled input and result

### Requirement: Assistant replies name objects instead of printing their ids
The assistant system prompt SHALL tell the model to refer to dashboards, pipelines, Outputs, panels and data sources by
name, never by id, in replies to the user. The chat SHALL also replace, in the rendered reply's markdown text and
inline-code nodes, every id the conversation's name index knows with that object's name (or type phrase). Fenced
code, link URLs and image URLs SHALL be left unchanged, and the persisted text SHALL be unchanged.

#### Scenario: A known id in a reply is shown as its name
- **WHEN** an assistant reply contains an id that an earlier `find` result in the conversation named "Orders"
- **THEN** the rendered reply's visible text shows "Orders" and does not contain the id

#### Scenario: A link to a known object keeps its target
- **WHEN** a reply contains `[the dashboard](/dashboards/<id>)` and the same id in prose, and the id is known
- **THEN** the prose shows the name while the link's href still contains the id

#### Scenario: Recovered replies read the same way
- **WHEN** a reply is recovered by the converse recovery poll
- **THEN** its tool steps and reply text render exactly as they would for a normal converse response
