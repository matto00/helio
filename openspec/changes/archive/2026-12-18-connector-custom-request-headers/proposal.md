## Why

Some APIs (Linear's GraphQL CSRF block is the motivating case) need request headers beyond the credential. The
backend already stores and sends `config.defaultHeaders` on a connector, but nothing validates it, a malformed value
silently drops the connector's whole auth shape, and no connector form lets a user set it (per-source headers exist).

## What Changes

- Backend: validate `config.defaultHeaders` on `POST /api/connectors` and `PATCH /api/connectors/:id` (object of
  string to string; header-token names; no CR/LF/NUL; count and length limits; reserved and credential-carrying names
  refused with a `400` naming the header). A refusal writes nothing.
- Backend: a `Content-Type` default header becomes the request entity's content type for a body-carrying request whose
  source sets no `bodyContentType` (Pekko never sends a raw `Content-Type` header, so it is otherwise silently dropped).
- Backend: `ConnectorAuthShape` reads a stored non-string header entry without collapsing the whole shape to
  `authType: "none"` (existing rows read back unchanged).
- Frontend: an "Advanced" disclosure, collapsed by default, holding a request-headers list, in the Add connector
  modal (`CreateConnectorModal`, also opened from the source form's `ConnectorSelectField`) and the Edit connector
  modal (`EditConnectorModal`). Not in `InlineConnectorSetup` (agent-proposal credential capture) or the completion
  page: those capture a credential for an agent-drafted connector; headers are added afterwards via Edit.
- Docs: helio-api-contract skill and the connectors README.

## Capabilities

### New Capabilities

- `connector-custom-headers`: per-connector extra request headers - validation, precedence against the credential and
  driver-owned headers, Content-Type handling, and the Advanced form section.

### Modified Capabilities

(none)

## Impact

`ConnectorEntityService`, `ConnectorAuthShape`, `RestRequestComposer`, a new header validator in
`domain/connectors`; connector modals and types in `frontend/src/features/connectors`. No migration, no wire-shape
change beyond new `400`s. helio-mcp unchanged: `create_connector` keeps refusing `defaultHeaders`.

## Non-goals

- Secret header values (the credential stays in its own field), header templating, per-source header UI changes.
- POST/body support for sources (already exists: `method`, `body`, `bodyContentType`).
- An agent (helio-mcp) surface for headers. A real-Linear check (left to the owner).
