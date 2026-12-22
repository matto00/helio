## Why

`PATCH /api/connectors/:id` replaces a connector's config but never touches its credential
(`ConnectorRepository.update` writes name, baseUrl, config and updatedAt only). A `bearer` or `api_key` connector
patched to `oauth2` (Google Sheets) or to `none` keeps its encrypted secret row although nothing reads it any more.
An unused secret is pure exposure: it should be gone as soon as the auth kind stops using it.

## What Changes

- A PATCH whose MERGED config moves a connector from an auth kind that uses its stored secret (`bearer`, `api_key`)
  to one that does not, named explicitly (`authType` exactly `none` or `oauth2`; a missing or unknown value keeps
  the secret), retires that secret in the same transaction as the config update: the old
  `connector_credentials` row is deleted and the connector is re-bound to an empty credential, which is exactly what
  create stores for a `none`/`oauth2` connector (so the connector does not turn pending).
- Any failure in that transaction (config update, new row, re-bind, delete) rolls all of it back: the connector keeps
  its old config and its old, still-decryptable credential.
- Transitions that keep using the secret (`bearer` <-> `api_key`, same kind) and transitions out of a kind with no
  secret leave the credential untouched. `oauth2` -> anything stays refused (400, existing rule).
- The helio-api-contract skill and the connector-management spec state the rule.

## Capabilities

### New Capabilities

### Modified Capabilities
- `connectors/connector-management`: adds a requirement that an auth-kind change to a kind with no stored secret
  retires the old credential atomically with the PATCH.

## Impact

- Backend: `ConnectorEntityService.update`, `ConnectorRepository` (a new transactional update path), tests.
- Docs: `.claude/skills/helio-api-contract/SKILL.md`. No schema change expected (the request shape does not change);
  the executor confirms no schema describes credential behaviour on PATCH.
- No migration, no frontend change.

## Non-goals

- `none` -> `bearer`/`api_key` with no credential supplied (the connector keeps an empty credential; rotation is the
  way to bind one). Reported, not changed.
- Pending connectors (no credential row) and non-REST kinds whose auth is not chosen through `config.authType` beyond
  what the transition survey finds.
- Generic OAuth2 (HEL-595).
