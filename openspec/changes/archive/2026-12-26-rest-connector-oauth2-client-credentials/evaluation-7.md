## Evaluation Report — EVAL_CYCLES=4 (evaluation-7.md)

Reviewed commit `5fd40cce44f162fbc652919313b2fc0d40c7ba98` (since the last review: `efc6bfd03..5fd40cce4`), live base `79437e2f694774dd58fabc9f86a21347cfadf957`. The diff is one dialog, its new spec and two documents.

### Phase 1: Spec Review — PASS

Change request 1 of `evaluation-6.md` is fixed, and so is the suggestion about 390 px:

- After a `409` the message names every address that changed, the token URL first.
- Each field is judged alone: one the person edited stays, one still as last shown takes the stored value. A client ID that was typed is no longer replaced.
- The next Save sends, as the expected addresses, the ones the message named.
- The message takes focus, so it is in view at every size.

### Phase 2: Code Review — PASS

`readAgain` reads the Connector once and compares it with what the dialog last showed, field by field. What it shows then becomes the new reference, so a second change is found and named in the same way. When the Connector cannot be read again,
or no longer signs in this way, the old expected addresses stay and the server refuses the next Save. No path sends the secret with an expected address the dialog did not show.

The new spec covers both addresses changed with a typed client ID, a second `409`, typed addresses that stay, and a change of the other settings only. It asserts the message, its focus, the fields and the requests.

Gates, run by the evaluator:

| Gate | Result |
| --- | --- |
| lint, `format:check`, typecheck, frontend build, schema drift, OpenSpec hygiene | exit 0 |
| `npm test` (the connector files included) | root 1,431 passed; frontend 14,008 passed; 0 failed |
| e2e `hel595`, `hel2274` | 5 passed |

No backend file changed since `evaluation-6.md`, so its backend result stands.

### Phase 3: UI Review — PASS

Run in the app at 1440 and 390 px, light and dark, with a second session of the owner changing the Connector while the dialog was open:

| Step | Seen in all four runs |
| --- | --- |
| Both addresses changed, client ID typed | Both named, token URL first; the typed client ID kept; the untouched scope follows; the secret kept |
| Changed again, then saved | A second `409` names the new token URL; that request carried the addresses the first message had named |
| An unusable token URL typed | The server's `400` shown in the same place, nothing lost |
| Corrected and saved | Saved with the typed client ID and the addresses last shown; the stored Connector matches the request |
| Changed to no authentication elsewhere, then saved | Refused with `400`, nothing written |

The message has focus and is fully in view each time. No overflow and no page error; the console holds only the browser's lines for the deliberate refusals.

### Overall: PASS

### Non-blocking Suggestions

- The dialog writes its own `<p class="inline-error">` because the shared `InlineError` takes no ref. Letting `InlineError` accept one would keep a single component for this message.
- When the Connector was changed to no authentication meanwhile, the `400` names API fields (`clientCredentials`, `expectedTokenUrl`). A sentence for people would be clearer; the case is rare.
