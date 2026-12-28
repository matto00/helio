## ADDED Requirements

### Requirement: An access token cannot weaken TLS on a source that keeps its password

A request authenticated by a personal access token (an MCP client that signed in with OAuth holds one) SHALL NOT weaken
the `tlsMode` of an existing SQL source whose stored password is not empty. `verify` protects more than `insecure`, and a
missing or unknown stored value counts as `verify`. The decision SHALL be made on the locked stored row, so it also holds
when that row changed after the request read it. A patch that names `tlsMode` SHALL be refused with `403` and a message
that says a signed-in session is needed and that it is changed in the app; a patch that does not name it but would put
back a weaker mode it read earlier SHALL be refused with `409`. A refusal SHALL write nothing (no name, config, timestamp
or audit entry) and SHALL NOT contact the source. Ownership (`404`) and the request's own checks (`400`) come first. With a
token, strengthening the mode, sending the stored mode back, and every other edit SHALL work as before. A signed-in
session SHALL still be able to turn verification off.

#### Scenario: A token cannot turn verification off

- **WHEN** a personal access token of the owner patches a `verify` SQL source with `config: {tlsMode: "insecure"}`
- **THEN** the response is `403`, says this needs a signed-in session and is changed in the app, and the stored source is
  unchanged

#### Scenario: The rest of the refused request is not applied

- **WHEN** the same patch also carries a `name`, a `rowCap` or a `query`
- **THEN** the response is `403`, none of them is stored, and the source is not contacted

#### Scenario: A signed-in session still can

- **WHEN** the owner, signed in, patches the same source with `config: {tlsMode: "insecure"}`
- **THEN** the response is `200` and the stored `tlsMode` is `insecure`

#### Scenario: A token can turn verification on

- **WHEN** a token patches an `insecure` SQL source with `config: {tlsMode: "verify"}` or `config: {tlsMode: null}`
- **THEN** the response is `200` and the stored `tlsMode` is `verify`

#### Scenario: An unchanged value is not weakening

- **WHEN** a token patches a grandfathered `insecure` SQL source with `config: {tlsMode: "insecure", rowCap: 2000}`
- **THEN** the response is `200` and `rowCap` is stored

#### Scenario: A source with no stored mode is protected as verify

- **WHEN** a token patches a SQL source whose stored config has no `tlsMode` with `config: {tlsMode: "insecure"}`
- **THEN** the response is `403` and nothing changes

#### Scenario: A token's edit cannot undo a switch it did not see

- **WHEN** the owner switches a source to `verify` while a token's `config: {rowCap: 2000}` edit, which read the source
  before that, is being applied
- **THEN** the edit is refused with `409`, and the stored `tlsMode` stays `verify`

## MODIFIED Requirements

### Requirement: Only the owner controls the opt-out, and it is always visible

Only the source's owner SHALL be able to set or change `tlsMode`, at create (web form, `POST /api/sources`, inline
pipeline roots including helio-mcp `create_pipeline`'s, helio-mcp `create_sql_data_source`) or later by config edit
(web settings form, `PATCH /api/data-sources/:id`, helio-mcp `update_data_source`; an access token, and so helio-mcp, can
only strengthen it there while the source keeps a password). Every `insecure` SQL source SHALL
show the warning "TLS verification is off: this database's password and data can be read or changed in transit." on the
SQL create form when the opt-out is chosen, on the source detail panel whether or not its settings form is open, in
the source's settings form, in the helio-mcp `create_sql_data_source`, `update_data_source`, `create_pipeline` and
`add_root` (for an inline SQL root) results, and on its item
in the full (non-lean) helio-mcp data source listing. Lean listings and the workspace-context summary,
which carry no per-source warnings, are unchanged.

#### Scenario: Grantee cannot change tlsMode

- **WHEN** an editor grantee patches a SQL source's `tlsMode`
- **THEN** the response is the same `404` a stranger gets and nothing changes

#### Scenario: Detail panel warns with settings closed

- **WHEN** the owner opens a grandfathered `insecure` SQL source and does not open Edit settings
- **THEN** the detail panel shows the warning

#### Scenario: MCP update can switch the mode

- **WHEN** an agent calls helio-mcp `update_data_source` with `config: {tlsMode: "verify"}` on an `insecure` SQL source it
  owns, and then with `config: {tlsMode: "insecure"}`
- **THEN** the first call updates the source, and the second is refused with the message that it is changed in the app

#### Scenario: MCP output warns

- **WHEN** an agent creates a SQL source with `tlsMode: "insecure"` through helio-mcp, edits another setting of an
  `insecure` one, or lists sources (not lean) including one
- **THEN** the tool output carries the warning text for that source
