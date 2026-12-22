# HEL-2228: Changing a bearer connector to OAuth keeps its old credential

## Description

When a bearer-token connector is PATCHed to `oauth2`, its stored bearer credential row stays. A secret that is no
longer used should be deleted when the auth kind changes.

origin_kind: followup
origin_ticket: HEL-514 (Google Sheets connector config UI + MCP create tool)

Labels: Bug, Follow-up. Priority: Medium. Project: Helio — Platform Readiness.

## Acceptance criteria (from the ticket and the driver brief)

- When a connector's auth kind changes to one that uses no stored secret, the secret the old kind used is deleted.
- Red first: a live lane DB shows the credential row surviving a bearer -> oauth2 PATCH on the base commit.
- Every auth-kind transition the connector model allows is checked; the PR lists each and what it leaves behind.
- The delete is in the same transaction as the PATCH: a PATCH that fails after the delete would run keeps the old
  credential (proven by a test that forces that failure).
- No credential value appears in logs, test output or evidence (rows are checked by id or count).
- If the API contract, schemas or the helio-api-contract skill describe credentials on an auth-kind change, they are
  updated in the same change.
