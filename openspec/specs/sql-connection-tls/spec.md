# sql-connection-tls Specification

## Purpose
Defines how a SQL source's connection is protected in transit: TLS with server verification by default, a per-source
opt-out the owner controls, how the opt-out is surfaced, and how existing sources were grandfathered.

## Requirements

### Requirement: SQL sources connect with verified TLS by default

A `sql` source's config SHALL accept an optional `tlsMode` of `verify` or `insecure`; an absent `tlsMode` SHALL mean
`verify`. Any other value or type SHALL be a `400` naming `tlsMode`, never coerced. Under `verify` every connection to
the source (runs, dry runs, previews, samples, refresh, infer, create and the connection test) SHALL require TLS, verify
the server certificate against the server's default trusted certificate authorities, and verify that the certificate
matches the configured host (Postgres `verify-full`, MySQL `VERIFY_IDENTITY`). A server that offers no TLS, presents a
certificate no trusted authority signed, or presents a certificate for another host SHALL be refused before the password
is sent in a form an impostor can read and before any query runs.

#### Scenario: New source defaults to verify

- **WHEN** an owner creates a SQL source with no `tlsMode`
- **THEN** connections to it use verified TLS

#### Scenario: Untrusted certificate is refused (Postgres)

- **WHEN** a Postgres source in `verify` mode points at a server presenting a self-signed certificate
- **THEN** the connection fails with the curated TLS message and no query runs

#### Scenario: Untrusted certificate is refused (MySQL)

- **WHEN** a MySQL source in `verify` mode points at a server presenting a self-signed certificate
- **THEN** the connection fails with the curated TLS message and no handshake response carrying credentials is sent

#### Scenario: Host mismatch is refused (MySQL)

- **WHEN** a MySQL source in `verify` mode points at a server whose trusted certificate names another host
- **THEN** the connection fails with the curated TLS message

#### Scenario: Server without TLS is refused under verify

- **WHEN** a source in `verify` mode points at a server that does not offer TLS
- **THEN** the connection fails with the curated TLS message

#### Scenario: Bad tlsMode is refused

- **WHEN** an owner creates a SQL source with `tlsMode: "off"` or `tlsMode: true`
- **THEN** the response is `400` naming `tlsMode` and nothing is stored

### Requirement: The insecure opt-out encrypts when offered but never verifies

Under `tlsMode: "insecure"` a connection SHALL use TLS when the server offers it, SHALL NOT verify the certificate or
host, and SHALL still connect to a server that offers no TLS (Postgres `prefer`, MySQL `PREFERRED`).

#### Scenario: Opt-out connects to a self-signed server

- **WHEN** a source in `insecure` mode points at a server presenting a self-signed certificate
- **THEN** the connection succeeds

#### Scenario: Opt-out connects to a MySQL server without TLS

- **WHEN** a MySQL source in `insecure` mode points at a server that does not offer TLS
- **THEN** the client proceeds with the login handshake instead of refusing

### Requirement: A TLS failure names the opt-out

A connection to a `verify` source refused for a TLS reason (no TLS offered, an untrusted certificate, or a certificate
for another host) SHALL surface one curated message that contains no host, user, password, certificate content or
driver text, says the server did not pass TLS verification, and names setting the source's `tlsMode` to `insecure` as
the opt-out. It SHALL reach every surface that shows a SQL connection or execution failure: a run's error log (named for
the source), a dry run and step/Output preview (`422`), the sample, source preview, refresh, infer and
analyze-proposal routes (`422`),
create and config-edit `fetchError`, and the connection test's error. A connection failure of an `insecure` source SHALL
NOT carry this message; it keeps the existing generic SQL failure message.

#### Scenario: Run error names the opt-out

- **WHEN** a pipeline run reads a `verify` SQL source whose server certificate is untrusted
- **THEN** the run's error names the source and carries the curated TLS message, which mentions `tlsMode` and `"insecure"`

#### Scenario: Sample route answers 422

- **WHEN** the owner requests the sample of a `verify` SQL source whose server offers no TLS
- **THEN** the response is `422` with the curated TLS message

#### Scenario: Host mismatch is a TLS failure

- **WHEN** a `verify` source's server presents a certificate a trusted authority signed for another host
- **THEN** the connection fails with the curated TLS message

#### Scenario: Insecure failures keep the generic message

- **WHEN** an `insecure` source's connection fails during a broken TLS handshake
- **THEN** the error is the existing generic SQL failure message, not the TLS message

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

### Requirement: Existing SQL sources were grandfathered as insecure

Every SQL source that existed before this change SHALL be stored with `tlsMode: "insecure"` (owner ruling 2026-12-07),
so it keeps connecting, shows the warning, and its owner can switch it to `verify`.

#### Scenario: Pre-existing MySQL source keeps working

- **WHEN** a MySQL source created before this change reads from a server without TLS after the upgrade
- **THEN** it still connects, and its settings show the warning

### Requirement: A pool never crosses TLS modes

A pooled SQL connection opened under one `tlsMode` SHALL NOT be reused after the source's `tlsMode` changes.

#### Scenario: Switching to verify drops the old pool

- **WHEN** an owner switches a pooled source from `insecure` to `verify`
- **THEN** the next read opens a new connection under `verify`

### Requirement: The source list flags an insecure SQL source

The `/sources` list SHALL show a warning badge on the row of every SQL source whose `tlsMode` is `insecure`. The
badge SHALL use the same warning-badge treatment as the list's paged-read early-stop badge (icon plus text, never
colour alone, the warning colour token) and SHALL have the accessible name "TLS verification is off: this database's
password and data can be read or changed in transit." A SQL source whose `tlsMode` is `verify` or absent, and every
non-SQL source, SHALL show no such badge. The list SHALL read only the source's `tlsMode` for this and SHALL NOT
render any credential field.

#### Scenario: Grandfathered insecure source is flagged in the list

- **WHEN** the owner opens `/sources` and one of their SQL sources has `tlsMode: "insecure"`
- **THEN** that source's row shows the badge, exposed with the TLS warning sentence as its accessible name

#### Scenario: Verify source is not flagged

- **WHEN** a SQL source has `tlsMode: "verify"`, or no stored `tlsMode`
- **THEN** its row shows no TLS badge

#### Scenario: Non-SQL source is not flagged

- **WHEN** the list shows a REST, CSV or dataset source
- **THEN** its row shows no TLS badge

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
