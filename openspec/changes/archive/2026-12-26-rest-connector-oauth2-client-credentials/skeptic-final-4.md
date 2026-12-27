## Skeptic Report — final gate (round 4, skeptic-final-4.md)

Reviewed commit `4db33d047c59c104228601e2b8c9475f4a4c3216` against live base `3e0b4692131e9624c038ee9f9f299818d8b43a07`.

### What I verified (with evidence)

- **Whole production diff read** (backend, frontend, `helio-mcp`, schemas, docs), with the write paths it uses.
- **Backend specs run by me**: 94 suites, 1,216 tests, 0 failed (this change's specs, my probe, and the REST, paging, retry, Google Sheets, connector, completion and pinned exchange specs). Not repeated: Jest, lint, format,
  typecheck, build and hygiene checks; `evaluation-8.md` gives their exit codes.
- **Races** (throwaway probe, 60 rounds, real sockets, a third of the API answers a `401`): re-keys, a secret-only rotation, patches, moves by an access token and reads on one Connector at a time.
  - 77 rotations were applied and 163 refused; no move by an access token was applied.
  - Each of the 129 token requests carried the secret of that token URL, and each of the 528 API requests the token of that host.
  - A change to `none` that also moves the base URL, raced with reads and re-keys (applied 42 times): the new host got 42 requests, none with an `Authorization` header, and the secret was gone.
- **D3 (cache and redaction): sound.** A fetch stores its result only into the entry it was started for. A committed rotation, change to `none` or delete removes the entry on that instance. The redaction strings leave with the entry and never serve a fetch. The stated limits are acceptable.
- **D5 "Merged with HEL-2274": sound.** Both addresses must be named, are compared on the locked row, and cannot be moved by an access token. A pending Connector's origins, settings and type cannot change.
- **D7: right in what the lookup returns, not in how the page shows it**: change request 1.
- **Other auth types**: the first attempt makes the same call with the same limits; only a cached client-credentials token can cause a repeat.
- **UI in the running app** (1440 and 390 px, light and dark, beside a bearer Connector's create form and completion page): create, edit, sign-in dialog, its `409` message and the completion page use the shared fields and spacing, with no overflow
  and no page error, and equal quality in both themes. After a `409` the dialog names both changed addresses, keeps typed fields, and the next Save sends the addresses it named.

Evidence: `.concertino/runs/HEL-595/evidence/.concertino/scratch/HEL-595/skf4/` (`ui.txt`, `probe-lines.txt`, `SkepticRaceProbeSpec.scala.txt`, `M-*.png`, `complete-spoof-light-desk.png`).

### Acceptance criteria

| # | Result |
| --- | --- |
| 1 to 7 | Met: code read, the specs and the probe above |
| 8 | Met except for the completion page: change request 1 |

### Verdict: REFUTE

### Change Requests

1. **Blocking. The client ID must not be able to read as part of what the completion page says about the addresses.** `ConnectorCompletionPage.tsx` puts the client ID inside the sentence that names the addresses, before the API address. The person who
   prepared the Connector chose that text: up to 512 printable characters, spaces and punctuation included. A client ID written as a sentence then stands on the page as Helio's own statement about where the access token goes, in the same bold as the real
   addresses. The real address is still shown after it, but the page contradicts itself, and the person typing the secret cannot tell which part is Helio's. Seen in all four combinations of theme and size.
   - Required:
     - Show the three values apart from each other and from the prose, each with its own fixed label (for example a short list: the client secret goes to, the access token goes to, client ID). Both addresses come before the client ID, and no text of the
       page follows the client ID on its line.
     - The client ID reads as a value (the forms already show it in the monospace style), and a long one does not push the addresses out of view.
     - The field still refers to the labels and values for screen readers.
     - A Jest case, red first, with a client ID that holds a sentence and an address: each address stands alone under its label, and the client ID's text only under its own.
     - The matching wording in D7. Nothing changes in the API or in what a client ID may hold.

### Non-blocking notes

- "A credential is needed to finish setting up this Connector." could say "client secret" for this type.
- `ChangeSignInModal` writes its own `inline-error` paragraph; an `InlineError` that accepts a ref would keep one component.
