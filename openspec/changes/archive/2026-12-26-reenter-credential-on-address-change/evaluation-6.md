## Evaluation Report — EVAL_CYCLES=3 (evaluation-6.md)

Reviewed at `9f6212fd846430ad3ba8d7887f6e9fa39b4fb32a` against base `92dcc42bf`. The review covers `9feb19930..9f6212fd8` in full: the change
request of skeptic-final-2.md, that a credential replacement says which address it is for.

### Phase 1: Spec Review — PASS
Issues: none.

**The refusal and its place.** A `PUT .../credential` with neither `expectedBaseUrl` nor `baseUrl` is `400` and writes nothing. The order in the
code is the order in D3: empty credential, absent (`404`), `oauth2`, no address named (not for a pending Connector), `baseUrl` empty or
not permitted; then on the locked row pending, a token's move (`403`), a changed address (`409`).

**Clients of the route in the repository.** The web app has two (`EditConnectorModal`, `RotateCredentialModal`); both always send
`expectedBaseUrl`. `helio-mcp` and the scripts have none. The specs that expect success name an address; the others expect a refusal that
comes earlier.

**D3 "Edits in sequence", cell by cell:**

| Row | Replace | Move | Complete a pending one |
| --- | --- | --- | --- |
| Remove the credential | Right. `ConnectorEditSequenceSpec`, first case; live: none named `400`, old address `409`, stored one `200` | Right: `baseUrl` is the destination, spec and live | Right: only a Connector with a credential can lose one |
| Change the sign-in kind | Right, second case | Right, "moving after other edits" | Right: the move is refused, the path may change, the completion binds at the same origin (spec) |
| Move, and move back | Right, third case and live: none named `400`, the address the owner saw `200` | Right, as above | Right: `patch` refuses a pending move first |
| Delete, and create again | Right, fourth case and live `404` | Right: same lookup | Right: the token row goes with the Connector (`ON DELETE CASCADE`, V103; `ConnectorCompletionServiceSpec`); live `400`, the usual refusal |

"No edit returns a Connector to pending" holds: no writer sets `credential_id` to null, and the foreign key is `ON DELETE RESTRICT`.

The two spec deltas, the API reference, the README and the scaladoc say the same as the code. The added text and the commit messages are neutral.

### Phase 2: Code Review — PASS
| Gate | Result |
| --- | --- |
| lint, `format:check`, typecheck, frontend build | all exit 0 |
| every `check:*` of the pre-commit hook, `openspec validate --strict` | all pass |
| `npm test` | 1427 root and 13934 frontend tests passed |
| `e2e/hel2274-connector-address.spec.ts` | 4 passed |

- **Backend tests, judged by reading (I ran no sbt)**: the red run fails 5 tests and mutation 8 (the missing address accepted) fails the same 5.
  Each sequence runs with the edits made in a session and with a token. The overlap spec keeps the case without `expectedBaseUrl` as "names only a
  new path", so the comparison with the address read at the start stays tested.
- **Full backend suite** (run by the orchestrator): on `9feb19930` all five legs passed, 15806 tests, 0 failed. On this commit leg 0 passed,
  3052 tests, 0 failed; the later legs were still running and are not part of this verdict. They must be green before the merge.
- **Split jest file**: nothing lost. All 21 case titles from before are in the two files, one of them reworded and stricter (it now also
  checks that the server's text is gone), plus one new case. The shared setup is moved unchanged. All files are under 300 lines.

Issues: none.

### Phase 3: UI Review — PASS
In the running app on port 7706 (compiled backend started with `java`, lane database), 1280 and 390 px, light and dark
(`.concertino/runs/HEL-2274/evidence/eval6/`):
- After a `409` both dialogs say `This connector's address changed to <address>. Check it, then try again.`, name the new origin, and keep what
  was typed. The next attempt sends the fresh address. This settles the first note of evaluation-5.md.
- A 160-character address wraps in that message in both dialogs with 0 px sideways scroll.
- When the list cannot be read after the `409`, the server's text and the old address stay, and a second attempt is `409` again.
- The submit of an older completion page is accepted, at the address its link was made for. The request of an older "Replace credential"
  gets the `400` text, which says to reload.

Issues: none.

### Overall: PASS

### Non-blocking Suggestions
- Still open from evaluation-5.md, rare: when the Connector was moved elsewhere to the very address typed in the edit form, the credential
  field disappears after the `409`, and a second Save closes with "updated" without saving the typed credential. Nothing wrong is
  written.
- In "Replace credential" the error sits directly under the hint, with no gap. This is older than the change.
- Squash before pushing, as evaluation-2.md says.
