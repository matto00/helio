## Evaluation Report — EVAL_CYCLES=3 (evaluation-5.md)

Reviewed at `9feb19930b6e5ec81414c9afddac70db80394c19` against base `92dcc42bf`. The review covers `fedd71d00..09a2c1f9e` in full: the change
request of skeptic-final-1.md. The merge of `main` on top brings HEL-2269 (dashboard code) and touches no Connector file.

### Phase 1: Spec Review — PASS
Issues: none.
- **`expectedBaseUrl`** is implemented as the updated D3 says: optional, compared as text with the locked row; without it the row is compared
  with the address read at the start of the request, as before.
- **Order of the answers** matches D3: pending `400`, then a token's move `403`, then a changed address `409`.
- **D6**: every rotation from the form sends the address the form shows (`baseline`, never the store), and the list is read again after a `409`.
- D3, D6, the two spec deltas, the API reference and the code agree. The added text and the commit messages are neutral.

### Phase 2: Code Review — PASS
| Gate | Result |
| --- | --- |
| lint, `format:check`, typecheck, frontend build | all exit 0 |
| every `check:*` of the pre-commit hook, `openspec validate --strict` | all pass |
| `npm test` | 1427 root and 13933 frontend tests passed |
| `e2e/hel2274-*`, `e2e/hel1717-*` | 7 passed |

- **Backend tests, judged by reading (I ran no sbt)**: the route cases cover the address given and different (credential alone and with a
  move), given and equal, absent in a session and with a token, and `403` before `409`; the refusals also check that row and
  credential are unchanged. The red run fails on the two `409` cases. Mutation 6 (`expectedBaseUrl` ignored) fails the same two;
  mutation 7 (no owner filter) fails the "another user's Connector" case.
- **Classification of the new `403`** (`ExistenceNotLeakedRows`, section I of the 2026-10-02 document): correct. The service builds it in two
  places, and both come from a write on the row filtered by id and owner. Another user's id and an absent id get the same `404` on
  both routes, in a session and with a token, and the test has the owner's own `403` as a control.
- **Full backend suite** (run by the orchestrator): leg 0 passed, 2768 tests, 0 failed. Leg 1 was still running when I wrote this. The two
  specs that matter most here, `ConnectorOriginRoutesSpec` and `ExistenceNotLeakedRoutesSpec`, were not in the output yet. This
  verdict does not cover the legs that had not finished; they must be green before the merge.

Issues: none.

### Phase 3: UI Review — PASS
In the running app on port 7706 (the compiled backend started with `java`, lane database), with a tab that read the list before the
Connector was moved elsewhere, at 1280 and 390 px, light and dark (`.concertino/runs/HEL-2274/evidence/eval5/seen.txt`):
- **"Replace credential"**: names the old origin, sends it as `expectedBaseUrl`, gets `409`, and row and credential stay unchanged. The
  dialog then names the new origin and keeps what was typed; the next attempt sends that address and is saved for it.
- **Move from the edit form**: `409`, nothing written, the typed address and credential stay; the second Save sends the fresh expected
  address and is accepted.
- **The list cannot be read after the `409`**: the dialog keeps the old address and a second attempt is `409` again.
- In every case a saved credential went to the address the dialog named at that moment.
- **Live API**, session and token: different `409`, equal and absent `200`, an empty expected address `409`, a token's move with a
  different address `403`.
- Both dialogs are sound in both themes and widths; a long host wraps in the description with 0 px sideways scroll.

Issues: none.

### Overall: PASS

### Non-blocking Suggestions
- After a `409` the message still says "reload and try again", but the form has already read the address again, and only the small
  description text changes. In the dialogs, a text such as "This connector now sends to <origin>. Check it, then try again." would make the
  new address easier to notice.
- Rare overlap: when the Connector was moved elsewhere to the very address typed here, the credential field disappears after the `409`, and a
  second Save closes with "updated" without saving the typed credential. Nothing wrong is written, but the person may think it was saved.
- In "Replace credential" the error sits directly under the hint, with no gap. This is older than the change.
- Squash before pushing, as evaluation-2.md says.
