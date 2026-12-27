## Skeptic Report — final gate (round 5, skeptic-final-5.md)

Reviewed commit `f57e5f4c1f2256bfc7f2188617e00179909e30db` against live base `3e0b4692131e9624c038ee9f9f299818d8b43a07`.

### What I verified (with evidence)

- **Whole production diff read** (backend, frontend, `helio-mcp`, schemas, docs), with the code it calls: request composition, paging, error texts, connection test, completion, rotation.
- **Backend specs run by me**: 86 suites, 0 failed, in two runs of 382 and 589 tests (6 suites were in both): this change's specs, two throwaway probes, and the REST driver, paging, retry, connection test, Google Sheets, connector, completion, credential and pinned exchange specs.
- **Frontend run by me**: Jest for the connector feature (21 suites, 176 tests, 0 failed), typecheck and lint exit 0. Not repeated: the full Jest run, format, build, schema and hygiene checks; `evaluation-9.md` and `evaluation-10.md` give their results.
- **Where the secret and the token go: sound.** Probe over real sockets, a third of the API answers a `401`, 60 rounds of re-keys, a secret-only rotation, patches, moves by an access token and reads on one Connector at a time:
  - 78 rotations applied, 162 refused, no move by an access token applied.
  - Each of the 130 token requests carried the secret of that token URL. Each of the 515 API requests carried the token of that host.
  - A change to `none` that also moves the base URL, raced with reads and re-keys (applied 40 times): 40 requests reached the new host, none with an `Authorization` header, and the secret was gone.
- **Where the secret can show: nowhere found.** 19 requests that carry the secret but cannot be used (cut-off JSON, a wrong shape, the secret under a wrong key, in the token URL or as another setting, a stale rotation) were sent to create, update, rotation, pending create and
  completion. No answer and no log line held it.
- **D3 (cache and redaction): sound.** A fetch stores its result only into the entry it was started for. A committed rotation, change to `none` or delete removes the entry on that instance. The redaction strings leave with the entry and never serve a fetch. The stated limits are acceptable.
- **D5 "Merged with HEL-2274": sound.** Both addresses must be named, are compared on the locked row, and cannot be moved to another origin by an access token. A pending Connector's origins, settings and type cannot change.
- **D7: sound, and change request 1 of `skeptic-final-4.md` is done.** Three labelled rows, both addresses first, the client ID last in its own monospace box, no page text around it, two lines at most until "Show all". Looked at with an ordinary client ID, one that
  reads like a sentence naming another address, and one padded with spaces that copies a row's label: the real addresses stay in view above it and nothing in the box passes for the page's own words. The field's description is the two address rows only.
- **Other auth types**: the first attempt makes the same call with the same limits, and only a cached client-credentials token can cause a repeat. Their completion page and forms are as they were.
- **UI in the running app** (1440 and 390 px, light and dark, beside a bearer Connector's create form and completion page): create, edit, sign-in dialog, its `409` message and the completion page use the shared fields, tokens and spacing, with no
  overflow and no page error, and equal quality in both themes. After a `409` the dialog names both changed addresses by origin, keeps typed fields, and the next Save sends the addresses it shows.

Evidence: `.concertino/runs/HEL-595/evidence/.concertino/scratch/HEL-595/skf5/` (`probe-lines.txt`, `SkepticLeakProbeSpec.scala.txt`, `ui/ui.txt`, `ui/M-*.png`).

### Acceptance criteria

| # | Result |
| --- | --- |
| 1, 2, 4 | Met: `RestSignedReads`, `ClientCredentialsTokens`, `ClientCredentialsReadApiSpec`, `RestClientCredentialsDriverSpec` |
| 3 | Met: `RedactionMatcher`, `OAuthTokenClient`, the outbound reply specs and the probe above |
| 5 | Met: the fakes listen on loopback, port 0 |
| 6 | Met: code read and the unchanged specs of the other types |
| 7 | Met: `ConnectorSignInWrites`, `ClientCredentialsConnectorOps`, `ClientCredentialsAddressRulesSpec` and the probe above |
| 8 | Met: forms, dialog, completion page and the MCP tool |

### Verdict: CONFIRM

### Non-blocking notes

- The client ID's box on the completion page has the same fill as the input under it, so it can be taken for a field. A box without the fill would tell them apart.
- With many spaces in a client ID, the collapsed box shows one word and a lone ellipsis. "Show all" gives the rest, so nothing is hidden.
- `ChangeSignInModal` writes its own `inline-error` paragraph; an `InlineError` that accepts a ref would keep one component.
