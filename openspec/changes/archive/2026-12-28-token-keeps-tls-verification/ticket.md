# HEL-2281: Decide whether an access token may turn off certificate checks on a SQL source that keeps its password

## Description

HEL-2274 makes a Connector ask for its credential again when it moves to another address, and a personal access token can't make that move. The same question is open for one setting of SQL sources: a token can change `tlsMode`, for example from verified to unverified TLS, while the stored password is kept. The password still goes to the same host, but Helio would no longer check that host's certificate.

Found by the HEL-2274 lane while it checked the neighbouring paths. That lane found the other neighbours safe, and lists them in `neighbours.md` of its archived change.

To decide (owner): leave it as it is / need a signed-in session to weaken TLS on a source with a stored password / need the password again

Done when the choice is made and, if it changes the behaviour, the API, the edit form and the docs follow it, with tests.

## Owner decision (Matt, 2026-12-26)

No. An access token can't turn off certificate checks on a SQL source that keeps its stored password; that is done in the app. Same rule as for moving a Connector that has a credential.

## Acceptance criteria

1. A request authenticated by an access token can't weaken `tlsMode` on a SQL source that keeps a stored password, on every path that can edit an existing source. It is refused, the refusal says it is done in the app, and nothing stored changes.
2. A signed-in user in the app still can.
3. With a token, strengthening and re-sending an unchanged value still work, and so do the other edits.
4. Sources stored before `tlsMode` existed (V155) behave correctly.
5. The API docs, the helio-mcp tool text and the specs follow. No migration.
