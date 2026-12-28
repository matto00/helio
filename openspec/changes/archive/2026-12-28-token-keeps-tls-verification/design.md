## Context

`SourceConfigEditService.patch` is the only place that applies a client-named `tlsMode` to an existing source, and it never looks at who is asking. HEL-2274 set the model for "a token may not do this": `user.tokenId.isDefined`, decided on the locked row, only when a non-empty secret is held, answered `403` with a sentence that says a signed-in session is needed (`ConnectorAddressWrites.patch`, `ClientCredentialsConnectorOps.TokenCannotMove`).

## Goals / Non-Goals

**Goals:** the owner's rule on every path that writes an existing SQL source's config.

**Non-Goals:** asking for the password again; changing the app's edit form; what a token may do when it creates a source (it sends that password itself); the assistant's consent rule; lost updates between two signed-in edits of a config.

## Paths that can change an existing source's stored `tlsMode`

| Path | Finding | Outcome |
| --- | --- | --- |
| `PATCH /api/data-sources/:id` with `config` | names `tlsMode`; also writes the whole merged config, read before the write | guarded (D2) |
| helio-mcp `update_data_source` | calls that route with a PAT | guarded by it |
| `PATCH /api/data-sources/:id` with only `name` | `DataSourceService.update` writes the config it read earlier back | name-only write (D3) |
| patch set `dataSource` update, its rollback and its undo; refinement; combined proposals; the assistant | the edit is `UpdateDataSourceRequest(name)`, through `DataSourceService.update` | covered by D3 |
| inline SQL roots of pipelines, proposals and patch sets; `POST /api/sources` | create a new source with the password the caller sent | not an edit |
| `updateConfigInternal` | REST connector migration at boot only | not reachable by a caller |
| `POST /api/sources/infer`, `/test` | take a whole config with its own password, never a stored source | not an edit |

## Decisions

**D1. "Weaken" is defined once, on the mode itself.** Each `SqlTlsMode` declares how much it protects (an abstract member, so a new mode does not compile without one): `Verify` above `Insecure`. `SqlTlsMode.weakens(from, to)` is `to` protecting less than `from`. The stored value is read by the existing decoder: a missing key or an unknown value is `verify`, so going from there to `insecure` weakens. V155 wrote `insecure` on every source older than the setting, so re-sending `insecure` on one of those is not weakening, and after a switch to `verify` it is.

**D2. The write decides, on the locked row.** `DataSourceRepository.update` answers `Either[DataSourceUpdateRefusal, DataSource]` with two refusals: not found, and weakened by a token. For a SQL source and a caller with a `tokenId` it locks the row (`FOR UPDATE`), decodes the stored config, and refuses when the new mode weakens the stored one and the stored password is not empty. It is the one method that writes a whole config, so a later caller can't miss the rule. A session's update runs as it does today.
Alternative rejected: only checking in `plan`. The row it read may be stale when it writes, and a second, early copy of the rule would make each one hide a break in the other.

**D3. A rename writes the name and `updated_at` only** (`DataSourceRepository.rename`, used by `DataSourceService.update`). Alternative rejected: keep the whole write and let D2 refuse a rename that raced. That answers "you may not turn off TLS" to someone who renamed a source. This also ends the same lost update for the other source kinds, as HEL-2274 did for Connectors.

**D4. The answers.**
- The patch names `tlsMode`: `403` (`ServiceError.Forbidden`): `Turning off TLS verification on a source that keeps its password needs a signed-in session, not an access token: change it in the app, in the source's settings`.
- The patch does not name `tlsMode`, but the config it read is older than the owner's switch to `verify`: `409` (`ServiceError.Conflict`): `This source changed while you were editing it: reload and try again`. This is HEL-2274's sentence for a row that moved.

**D5. Order.** Ownership (`404`), then the existing request checks (`400`), then the write's decision. So a bad `rowCap` next to `tlsMode: "insecure"` is a `400`, and a password sent with it is a `400` naming `password`, because a token can't replace the password of an existing source at all. There is no "new password in the same request" case. HEL-2274's `PUT` with a new address is refused to a token in the same way. A tuning-only edit claims room for the column list first (HEL-2239), so a busy server may answer `503` before the `403`; nothing is written in either case. A refusal happens before any re-read of the source.

**D6. What counts as a token** is `tokenId` being set, as in HEL-2274. An MCP client that signed in with OAuth holds a personal access token minted for it, so it counts as a token.

**D7. An empty stored password** has nothing to protect, so a token may still change the mode, as HEL-2274 accepts a move with no non-empty credential.

**D8. The assistant's consent rule stays as it is.** `AssistantTlsConsent` asks "did the user ask for this in their own words?" about a config the model wrote for a new source or a connection test. This rule asks "is the caller a signed-in session?" about a stored source with a kept password. The assistant has no action that edits a stored `tlsMode`, so today they never meet. If the assistant is called with a token and later gains such an action, both apply, because D2 reads the same caller.

**D9. The app's edit form is unchanged.** It uses a session, already warns while verification is off, and sends only `{tlsMode}`.

## Risks / Trade-offs

- A script that turns verification off with a token stops working. This is the owner's decision; the refusal says where to do it. A token can still turn it on, and can't then undo that; the MCP tool text says so.
- `SqlTls.RefusedMessage` tells API callers to set `tlsMode` to `insecure`. It stays true for creating a source and for the app. A token that tries it on a stored source gets the `403`, which explains itself.
- HEL-606 and HEL-542 change other branches of the same files. The overlap is textual only; resolve it at the merge from main.
- Rollback: revert the commit. No stored data changes.

## Migration Plan

None.

## Open Questions

None.

## Gate-Chain Implications Checklist

This branch also carries HEL-2305, which adds `check:test-rules` and its self-test to `.husky/pre-commit`.

- **What does it execute?** `node scripts/check-test-rules.mjs` above the report-only exit and
  `node scripts/check-test-rules.selftest.mjs` below it. The check reads git objects and runs no code from the tree. The
  self-test runs `git` in temporary repositories.
- **What environment does it inherit, and from where?** The check inherits the hook's `GIT_DIR` and `GIT_INDEX_FILE` on
  purpose (it reads the index being committed) and picks its mode from `GITHUB_ACTIONS` and `GITHUB_EVENT_NAME`. The
  self-test gives every child `gitChildEnv`, so no `GIT_*` or `GITHUB_*` reaches a fixture.
- **Does it write anything outside its own sandbox?** The check writes nothing. The self-test writes only under
  `mkdtemp(os.tmpdir())` and removes it.
- **Does it behave differently from a linked worktree than from a main checkout?** No. `MERGE_HEAD` is found with
  `git rev-parse --git-path`, a self-test case runs the check in a linked worktree, and both scripts passed
  `test-gate-in-isolation.sh` under this ticket.
- **What happens on its first run?** It judges the change being committed against the merge base with `origin/main`.
  On this branch it passes, with one note: a retitled repository spec case is paired as one test. A checkout without
  `origin/main` fails with the command to run.
