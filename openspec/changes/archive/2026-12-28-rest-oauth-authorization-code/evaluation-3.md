## Evaluation Report — EVAL_CYCLES=1 (evaluation-3.md)

Reviewed commit: `0a41530b4bb4a11e017b2921cfb9d94ddc113e0e`, base `b77e9a699` (resolved live; the merge took in all of main). This pass covers the merge `8a14e3834` and the commit after it.

### Phase 1: Spec Review — PASS

Issues: none. `design.md` and `changed-files.md` follow the two fixes. V176 (main) and V177 (this change) both apply on the recreated lane database.

### Phase 2: Code Review — PASS

**The merge: nothing of HEL-2266 is lost.**

- I took every line main added since the old base and looked for it in the merged tree. Ten files were changed on both sides. Only `RestRequestComposer.scala` (one comment) and `RestSignIn.scala` lost any of main's lines, and both were resolved by hand; the other eight hold every line.
- The 401 rule for Google Sheets has the same condition as main's: the credential was refused, the read failed, and the auth type is `oauth2`. The result is the same: `GoogleSheetsMessages.Reconnect`, no repeat. It now sits in `reported`, where such a credential has no issued token. The composer still puts the refusal mark on an `oauth2` request.
- Statuses and messages, the wrong shape under `header_row` included, come from `GoogleSheetsMessages`, `RestRowShape`, `SourceReadLimits` and `SourceReadRefusal`. This branch changes none of the four, so they are main's.
- `GoogleSheetsReadMessageSpec` passed in the recorded shards, unedited. It covers a 401 on a token that still looks valid: `422` on every surface, one request to Google.
- No Twitch or Google Sheets file differs from main, specs included.

**Our own 401 rules** are unchanged by the merge: the ownership branch, the awaited refusal and the repeat are as in evaluation 1, and their specs passed on the merged code.

**README move**: the two passages are in `TOKEN-URL-SIGN-IN.md` with all their facts, and the README links to it. The README is now 408 lines, shorter than on main, where it was already over the limit.

**`SignInNotConfigured`** is the same sentence as a named constant; it is now one of the known messages, so a run shows it instead of a general failure.

**Gates** (records read, not repeated). All 16 records on this code passed, and each log matches its recorded hash. Jest: 1,445 + 14,309. Backend: 8 shards, 16,856 passed, 0 failed, 27 canceled. The canceled tests are opt-in measurements as before, none of this change.

**Browser specs**, run once each through the gate runner:

- `hel595-oauth-client-credentials`: 1 passed, 6.6 s.
- The other specs I found that drive the create, edit or completion forms (`hel1717-connector-custom-headers`, `hel2274-connector-address`, `hel1010-completion-token-transport`, `hel1923-completion-stale-session`): 12 passed.

**The two fixes** each have a red run (one failing test, the one named) and a jest test. `disconnectWhenUnavailable` is optional and only the connector section sets it, so Twitch and Sheets render as before.

### Phase 3: UI Review — PASS

Real backend, light and dark at 1280 and 390 px. Evidence: `eval-app/sheet-third-refused.png` and `sheet-third-bare.png` in the run's evidence folder.

- A create refused by the server scrolls its message into view above the footer, at both widths. It does so again when the person has moved back up and gets the same refusal.
- On a server without `HELIO_API_URL`, "Sign in again" on a signed-in connector shows the "not set up" text with Disconnect beside it. Disconnect works there: no grant or token row stays, the button goes, and focus moves to the panel.
- No error from the app; the only console lines are the browser's own for the expected `400` and `503`.

### Overall: PASS

### Non-blocking Suggestions

- The create form checks for missing fields itself. If the person scrolls up and presses Create twice with the same field missing, the message does not change, so by the code the second press does not move focus to it (`CreateConnectorModal.tsx`, the effect depends on the text). I did not try it in the app.
