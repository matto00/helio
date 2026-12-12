## Standing Constraints

- [C1] Owner ruling 2026-12-12: the user-facing 422 refusal names no host or port; the model repair text keeps host:port; HEL-2090's database/user/password absence checks stay green.
- [C2] Red first: the new user-text assertions run and fail on main, and that red run is committed as .txt before any implementation code.

## 1. Seam fixture and red tests (compile on main)

- [x] 1.1 Add `shared-test-fixtures/refinement-refusal/user-texts.json` with the three D3 texts (`restHost`, `sqlHost`, `sqlTls`)
- [x] 1.2 `RefinementHostGateSpec`: flip the refused-message `host:port` assertions (:99, :187) to absence plus fixture equality; TLS (:200) to fixture equality; add repair-message assertions on ONLY the last message of `sendRequests(1)` (REST host and SQL host): contains refused `host:port` and `edits[0].roots[0]:`, excludes the fixture user text
- [x] 1.3 `RefinementWiredHostGateSpec`: flip :138 to absence plus fixture equality on the parsed `message` field; TLS (:149) likewise; keep `assertNoSqlValues`
- [x] 1.4 Drawer jest guard: a mocked InvalidProposal 422 carrying each fixture text renders verbatim with the existing "Try refining" hint (labelled a guard, not a red)
- [x] 1.5 Run the full `RefinementHostGateSpec` and `RefinementWiredHostGateSpec` files on the unchanged main code and commit the assertion-level red as `.txt` under the change dir (the drawer guard's green run noted in the same file as a guard)

## 2. Implementation

- [x] 2.1 Add `GateRefusal(modelText, userText)`; `RefinementPatchSetGate.check` returns it, model texts byte-for-byte unchanged, user texts per D3; in the same step move `RefinementPatchSetGateSpec` model-text assertions to `.modelText` and add `.userText` assertions (fixture equality, no host/port/`edits[`/`the user`/path/query, `assertNoSqlValues`); these do not compile on main and are not claimed as a behavioural red
- [x] 2.2 `RefinementService`: thread `GateRefusal` through `parseAndValidate`/`runAttempt`/`runRepair`; repair prompt gets `modelText`, the final 422 gets `userText`; parse/preview failures use one text for both

## 3. Verification

- [x] 3.1 The three backend spec files and the drawer test are green; the red run's failures are all gone
- [x] 3.2 Mutations (D5 a-d) each recorded red and restored: (a) 422 answers `modelText`; (b) repair prompt gets `userText` (the new repair-message assertions, not :165); (c) swap REST/SQL host user texts; (d) `errorCopyFor` InvalidProposal returns a fixed string or drops the hint
- [x] 3.3 Assistant connection-gate suites stay green (shared decision code untouched)
- [x] 3.4 Lint, typecheck, format, scalafmt/code-quality; no file this PR touches passes ~400 lines
