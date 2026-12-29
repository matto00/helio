## MODIFIED Requirements

### Requirement: Connectors surfaced in workspace context
`WorkspaceContextResponse` SHALL include a `connectors` list: one entry per Connector owned by
the caller, each carrying only `id`, `name`, `kind`, `host` (the base host/origin), `pending` and `needsSignIn` — built
via a dedicated, explicitly allow-listed projection, never `ConnectorMeta` verbatim and never a
`config`/`defaultHeaders`-derived value. `needsSignIn` is true only for a Connector whose owner has to sign in at a
provider before it can be read. `ConnectorAuthShape.defaultHeaders` is free-form,
user-supplied header data that can hold a credential-shaped value (e.g. a custom `Authorization`
header); it is never referenced by this projection's serialization code, by construction — not
filtered, not redacted, simply not read. This lets an agent see what it can author a REST source
against without a separate call.

#### Scenario: Workspace context includes the caller's Connectors
- **WHEN** `GET /api/workspace/context` runs for a caller with one or more Connectors
- **THEN** the response's `connectors` field contains one entry per Connector, each with exactly
  the keys `id`/`name`/`kind`/`host`/`pending`/`needsSignIn` — no `config`, `defaultHeaders`, `authType`, or
  credential-shaped field of any kind

#### Scenario: A Connector with credential-shaped defaultHeaders is still projected safely
- **WHEN** a caller's Connector has `config.defaultHeaders` containing an `Authorization`-shaped
  entry (a legitimate but sensitive custom-header auth configuration)
- **THEN** that Connector's `connectors` entry still contains only `id`/`name`/`kind`/`host`/`pending`/`needsSignIn` —
  the `defaultHeaders` value never appears anywhere in the response, proven by asserting the
  exact serialized key set of the entry, not merely the absence of a field literally named
  `credential`

#### Scenario: Workspace context omits another user's Connectors
- **WHEN** `GET /api/workspace/context` runs for a caller who owns no Connectors but another user
  does
- **THEN** the response's `connectors` field is an empty list, never another user's entries
