## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit: `5a8c2823bf393df1f89306e0b0160e513c31579f`, base `bb2a5dafcfc738aab9ccf78e1e2f2752346d17bf`.
Screenshots: `/home/matt/Development/helio/.concertino/runs/HEL-2323/evidence/eval1/`.

### Phase 1: Spec Review — FAIL

The eight ticket points, each seen in the diff and, where it has a screen, in the running app:

| Point | Result |
| --- | --- |
| Redirect address in the edit dialog, with Copy | Works for a ready and a pending Connector. Copy put the exact address on the clipboard. One flaw on a server that is not set up: change request 1 |
| Sign in keeps an unsaved name | Works, through the real callback for a declined access: the dialog is open again with the name, the stored name is unchanged |
| Log line names its callback | Correct for all three callbacks, by spec and in the gate log |
| Seed row step in `CONTRIBUTING.md` | Present. File, function, script and CI job exist; the "other than SET NULL" rule matches `ownerColumns` in `seeds.mjs` |
| Numeric host named as the server does | `https://011.8.8.8` is named so in the live dialog |
| Second Save stores the credential | Works live. After a real 409 the credential stays, and the second Save sends it with the fresh `expectedBaseUrl` |
| Pending Connector offers no Replace credential | No button and no mask, for bearer and for sign-in |
| Space above the message in Replace credential | 16 px between the hint and the message |

Issues:
- On a server without the sign-in setting the edit dialog says the same sentence twice (change request 1). Note N5 asked for this check.
- `design.md` D5 still describes one remembered origin; the code remembers all (change request 2).

Constraints: C1 holds: no server rule changed, and a typed credential can only go to the origin the hint names. C2 holds: the red runs are
committed, the guards are labelled. C3 holds.

### Phase 2: Code Review — PASS

Gates: `gate-run.sh check` answered REUSE on this code for lint, typecheck, format, test-rules, scala-quality, the connectors and sources
jest run (147 suites, 1402 tests) and the four backend specs (43 tests). Own spot check: jest for `src/app`, `src/store`,
`src/shared/session` and `src/features/auth`, 82 suites and 724 tests, passed
(`.concertino/runs/HEL-2323/gate-records/`, name `jest-app-store-spot`). `openspec validate --strict` passes.
Not run by anyone yet: the full backend suite and the full frontend suite. They stay for the final code.

The difference from D5, both parts judged:
- **Every origin asked for is remembered: right.** With only the last one, deleting and retyping one character of the host after a move
  would replace the memory, and Save would drop the credential again. The memory only matters while the stored address is on the typed
  origin, so it never asks in a case where nothing was typed for that origin.
- **State set during render: sound.** Both calls are behind a condition that the update makes false, so each settles after one extra
  render. It keeps N1 true in every render the user can see, which an effect would not. StrictMode in the browser showed no warning.

Skipped hook: the red commit `47107a1a9` used `-n`; it is disclosed with its reason.

Issues: none.

### Phase 3: UI Review — FAIL

Both themes at 1280 and 390 px. No layout break or sideways scroll in any dialog; no unexpected console error.

Open facts, settled by looking:
1. **Toast over the reopened dialog.** The toast is drawn inside the open dialog, on top, readable, and its dismiss button works while the
   dialog stays open with the name. The failure toast is still there after 6 s and after the dialog closes. The success toast goes away
   by itself after its normal time. With no unsaved name no dialog opens. A reload does not open it again.
2. **"Not set up" twice: yes.** Once before clicking Sign in, two identical paragraphs one above the other after it, in both themes and
   widths (`unset-after-*.png`). A pending Connector shows it once. New in this change: main has only the first of the two.
3. **Retry: stretched, the same as in the Add form.** 498 px wide at 1280 and 310 px at 390 in both (`retry-edit-*`, `retry-add-*`). The Add
   form is unchanged from main.
4. **Copy button.** 78 x 28 px, left-aligned, same look as in the Add form. The confirmation is beside it at 1280 and below it at 390.

Issues: change request 1.

### Overall: FAIL

### Change Requests

1. **Say "not set up" once.** `frontend/src/features/connectors/ui/EditConnectorModal.tsx`, the `signsInAtProvider` block that renders
   `RedirectAddressPending`, beside `ConnectorSignInSection`. For a Connector that is not pending, on a server whose redirect address is
   `unavailable`, the sentence must be on screen once, before and after clicking Sign in. Suggested: pass "not set up" from
   `redirect.status === "unavailable"` to `ConnectorSignInSection`, treat the grant as `unavailable` there, and render
   `RedirectAddressPending` in that state only while the Connector is pending. The user then also no longer sees "Sign in" above a sentence
   saying it cannot work. Disconnect must stay for a signed-in Connector (`OAuthGrantPanel` already does this). Hiding the lower
   sentence only after the click is also acceptable. Add one jest case: a ready Connector, address `null`, the start answered 503, the
   sentence counted once.
2. **Bring D5 in `design.md` in line with the code**: every origin asked for is remembered, and used only while the stored address is on the
   typed origin. The reason is already in `changed-files.md`.

### Non-blocking Suggestions

- `CONTRIBUTING.md`, step 5: the code span `ON DELETE SET NULL` breaks over two lines and the second starts at column 0. Reword so the
  span stays on one line.
- `RedirectAddressPending.tsx`: the stretched Retry button. Main does the same in the Add form; wrapping it once would fix both.

### Seen, no change asked

- At 390 px the redirect address is cut off in its field. Same in the Add form on main; Copy gives the whole address.
- At 390 px the toast covers the top few pixels of the dialog's footer buttons; both can still be pressed. Toast placement is as on main.
- The reopened dialog shows the focus ring on its title, because no pointer opened it. That is the shared `Modal`'s behaviour.
- A pending Connector's credential row has a slightly larger gap under its label, where the mask would be. Main has the same gap for a
  Connector without authentication.
- One of my page loads got `429` for two requests while my script loaded pages quickly; the dialog then showed Retry, as designed.
- The kept name is deleted by a sign-out and by a session answered 401 on an app page. On the public start page (`/`) no session check runs,
  so it stays until then, like the Google and Twitch records. Another user never sees it.
