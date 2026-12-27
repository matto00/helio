## Skeptic Report — final gate (round 3, skeptic-final-3.md)

Reviewed commit `fea676a366de72032c0c166988ea63ced9d24e80` against live base `01776fa433edf32a1c3cd498fb716545489177a4`.

### What I verified (with evidence)

- **Whole production diff read** (backend, frontend, `helio-mcp`, schemas, docs) with the code it calls: pinned exchange, paging, connection test, completion, the edit form.
- **Backend specs run by me**: 58 suites, 726 tests, 0 failed (this change's specs, REST driver, paging, retry, redaction, connection test, Google Sheets, outbound reply, connector, completion and address specs).
- **Jest run by me** for the connector features: 20 suites, 164 tests, 0 failed. Not repeated: lint, format, typecheck, build and hygiene checks; `evaluation-7.md` gives their exit codes.
- **Change request 1 of `skeptic-final-2.md`: done.** Every outbound client uses the quiet settings, failure lines hold exception classes only, and the filter is on both appenders. Its specs pass.
- **Change request 1 of `evaluation-6.md`: done.** In the running app, with another session changing both addresses while the dialog was open, the message names both, the token URL first. The typed client ID stayed, and the next Save sent the
  addresses the message had named. Same result at 1440 and 390 px, light and dark.
- **Token cache (D3): sound.** Read: a fetch stores its result only into the entry it was started for, and a rotation, a change to `none` or a delete removes that entry after its commit. A stale read cannot decrypt the deleted credential row. The redaction
  strings leave with the entry and never serve a fetch. The limits D3 names are acceptable.
- **Address rules (D5) for a completed Connector: sound.** Both addresses must be named, are compared on the locked row, and cannot be moved by an access token. A pending Connector's addresses cannot change after its link is made.
- **Reads of the other auth types**: the first attempt makes the same call with the same limits, and only a cached token can cause a repeat.
- **UI**: create form, edit form, sign-in dialog and completion page looked at in both themes at both sizes: no overflow, no page error, shared fields and spacing, equal quality in both themes.

Evidence: `.concertino/runs/HEL-595/evidence/.concertino/scratch/HEL-595/skf3/` (`ui.txt`, `pair-completion.png`, `M-*.png`).

### Acceptance criteria

| # | Result |
| --- | --- |
| 1 to 7 | Met: code read and the specs above |
| 8 | Met except for the completion page: change request 1 |

### Verdict: REFUTE

### Change Requests

1. **Blocking. The completion page must name both addresses of a client-credentials Connector.** D5 says that the secret goes to the token URL and the access token to the base URL, and that this type follows the address rules for both. The page and the lookup
   name the token URL's origin only. The person who types the secret did not choose either address, so the page has to show both before the submit.
   - The current spec `connectors/pending-connector-handoff` ("The completion page names the address the credential is for") requires the origin of the base URL for every valid token. This change has no delta for it, so the two specs would disagree after the archive.
   - Required:
     - `POST /api/connectors/completion/lookup` also returns the base URL's origin for this type, in an optional field of its own, from `SecretDestination.printableOrigin`. `destination` stays the token URL's origin.
     - The page says where the access token will be used, beside the sentence about the secret and tied to the field in the same way.
     - A delta for `pending-connector-handoff`, and the matching text in D5, D7, the rest-oauth2-client-credentials spec, the response schema, the shared fixture and the API contract entry.
     - A route case and a Jest case in which the two origins differ, red first.

### Non-blocking notes

- In the sign-in dialog the hint under "Client secret" says "The old credential is permanently deleted"; "The old client secret" would match the label.
- After the secret is submitted the page says "Credential submitted", and its button says "Submit credential"; the same remark applies.
- `changed-files.md` still lists `auth.css`, `SecretDestination.scala` and `ConnectorCredentialRetirement.scala` in its first sections, although they are as on `main` now.
