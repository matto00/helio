## Evaluation Report — EVAL_CYCLES=1 (evaluation-2.md)

Reviewed at `1c49118b0b2099e2f23045358aeaa56b3b66685c` against base `ca0b53247`.

### Change requests of evaluation-1.md
1. Neutral example host names in `SecretDestinationSpec`: done. The old text is still in the earlier commit `8b9ab6d58`, so the branch
   must be squashed before it is pushed.
2. Field stack of the edit form: done, 16 px between fields (measured) at 1280 and 390 px. The suggested `aria-describedby` and
   `aria-invalid` wiring and the mutation for the `PATCH` lock are in too.

### Phase 1: Spec Review — PASS
Issues: none.
- D8 is implemented as written: `destination` comes from `SecretDestination.printableOrigin` on the row the lookup already loads, so no
  extra query. The JSON schema, the API reference, the comments that said "ONLY", `neighbours.md` and the two spec deltas agree with it.
- **Refusals unchanged**: the refusal path is untouched. Live, an unknown, blank, superseded, expired and used token all gave the same
  `400` and body, with no address; a malformed body keeps its own fixed message.
- **Absent destination**: a stored address that does not parse gives only the other keys, and the page then shows no line and no
  `aria-describedby`.
- User info, path and query are not returned (exact key set, and a live base URL with all of them).
- The whole diff, the new red-run files and the commit messages included, is in neutral words.

### Phase 2: Code Review — PASS
Gates, all run by me on this commit:

| Gate | Result |
| --- | --- |
| lint, `format:check`, typecheck, frontend build | all exit 0 |
| every `check:*` in the pre-commit hook, `openspec validate --strict` | all pass |
| `npm test` | 1427 root and 13886 frontend tests passed |
| `services.sources`, `api.routes.sources`, `persistence.sources`, `domain.connectors` | 3518 passed, 0 failed, 8 cancelled |
| guard, budget, contract, schema, seam, completion and Connector specs (overlaps the row above) | 2711 passed, 0 failed, 7 cancelled |
| e2e hel2274, hel1717, hel1010, hel1923 | 10 passed |

The cancelled tests are opt-in measurements. `sbt testFull` was not run as one command; the rest is left to CI.
The D8 red runs fail for the right reason (1 backend, 3 jest). The `PATCH` lock mutation turns the rename and path-change overlaps red.

Issues: none.

### Phase 3: UI Review — FAIL
Checked in the running app: the completion page and the edit form (credentialed, no-auth, pending), 1280 and 390 px, light and dark, with a
short and a long host name; the completion page with the long host also at 768 px.
- **Completion page**: good in every state. A long host wraps inside the card, no sideways scroll, the line is tied to the field, and a
  submit completes the Connector at its stored address. The only console lines are the browser's notices of the session check (`401`) and
  of the refused token (`400`).
- **Edit form, short host, no-auth, pending**: good.
- **Edit form, long host**: broken, change request 1. The hint names the address in full but does not wrap. The dialog body scrolls
  sideways, and the part of the address past the edge is hidden: the text runs 246 px past the form at 1280 px and 434 px at 390 px
  (`.concertino/runs/HEL-2274/evidence/eval2/edit-cred-conn-390-light.png`, `edit-cred-conn-1280-light.png`, `pages.txt`). The form must
  name the origin (D6), so it has to be readable, as it is on the completion page.

### Overall: FAIL

### Change Requests
1. Let the address wrap in the edit form's hint: `overflow-wrap: anywhere`, as `ConnectorCompletionPage.css:6` does. The simplest place is
   `.ui-form-field__hint` in `frontend/src/shared/ui/FormField.css`; `.ui-form-field__error` can take it too. Two other texts of this change
   print an address and have the same missing rule, so treat them in the same pass: the "Replace credential" description with a base URL
   (`.ui-modal__description` in `shared/ui/Modal.css`) and the server message that names the stored origin (`.inline-error`).
   Add a long host to the sideways-scroll check in `e2e/hel2274-connector-address.spec.ts`, and measure the dialog's body
   (`.ui-modal__body`): the check there now measures the dialog itself, which reads 0 while its body scrolls.

### Non-blocking Suggestions
- `ConnectorCompletionService.describePending`: the comment still says it returns nothing beyond `ConnectorMeta.config`; the origin comes
  from `ConnectorMeta.baseUrl`.
