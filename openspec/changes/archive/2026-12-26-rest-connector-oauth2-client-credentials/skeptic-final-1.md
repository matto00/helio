## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed commit `0e4d2bcc0a610898628156f59ea0506f529cd769` against live base `ca0b532479c1ac0ace6ec66d132fec6335edfc0f`.

### What I verified (with evidence)

- **Whole production diff read**: backend, frontend, `helio-mcp`, schemas, docs, and the unchanged code it calls (outbound exchange, request issuer, completion, rotation).
- **Specs run by me**: 69 suites, 730 tests, 0 failed (every spec of this change, plus REST driver, paging, retry, Google Sheets, connector, completion, retirement and connection test). I did not rerun lint, typecheck or
  Jest; the evaluator's `evaluation-2.md` gives their exit codes and counts.
- **Where the secret can be sent.**
  - The secret goes to the token URL only. The token request checks the scheme again, uses the pinned address and follows no redirect.
  - Create, pending create and rotation share one validator. A PATCH is refused for another origin, block or auth type, and again on the locked row. Rotation compares the exact base URL on the locked row.
  - A pending Connector is refused before the unchecked rotation. No unchecked write path can turn another type into this one.
  - A stale read holds a deleted credential row, so its fetch fails. The repeat after a 401 uses the same Connector row, so it cannot mix versions.
- **Where the secret can show.** Token-endpoint failures give fixed texts; the log lines hold only the Connector id, host and a status or exception class (seen in my run). Decode errors do not quote the body. One gap: change request 1.
- **Design D3 amendment: sound.** The strings live in the token's entry and leave with it: refusal, eviction, replacement, or the timer at expiry, which holds only the Connector id. A fetch never uses them. The secret already passes
  through this process's memory on every fetch, and the longest stay (24 hours) is documented. The alternative is to decrypt the secret whenever an API answers with an error, which is worse. The list of spellings is incomplete: change request 1.
- **Other auth types after the move to `RestSignedReads`: unchanged.** The first attempt makes the same call with the same limit and reservations. The paging clock starts at the same point with the same budget. A repeat needs a token
  marked as cached, which no other type has. The connection test keeps its own limit and gets no outer timer.
- **UI, in the running app** (1440 and 390 px, light and dark, beside a bearer Connector's create, edit, replace and completion screens): no horizontal overflow, no console or page error. The new forms use the shared fields and the create
  form's spacing. Fixed values use the same disabled style as the replace-credential form. The completion page keeps the existing card and names the token URL's origin and the client ID. Both themes match.

Evidence: `.concertino/runs/HEL-595/evidence/.concertino/scratch/HEL-595/skf1/` (`probe-lines.txt`, `SkepticEscapedEchoSpec.scala.txt`, `M-light-desk-B.png`, `M-light-desk-C.png`, `M-dark-phone-P2.png`).

### Acceptance criteria

| # | Result |
| --- | --- |
| 1, 2, 4, 5, 6, 7, 8 | Met: code read, and the specs above cover them |
| 3 | **Not met** for a credential that an API quotes inside a JSON string (change request 1) |

### Verdict: REFUTE

### Change Requests

1. **A token or client secret that an API echoes in JSON-escaped form is not redacted.** `RestTokenRedaction.scrub` replaces the literal value, but the error text is the raw response body. In a JSON body `"` and `\` are always escaped, and many
   serialisers (PHP's `json_encode` by default) also write `/` as `\/`. An access token may hold all of these, and `/` is common in base64-style tokens and secrets.

   Measured with a throwaway spec on `ClientCredentialsApiHarness` (token `tok-AAAA/BBBB+CCCC==`, API answers 403 quoting it):

   | Echo | `fetchError` of `POST /api/sources` |
   | --- | --- |
   | plain (control) | `HTTP 403: {"message":"token [redacted] is not allowed"}` |
   | `/` written as `\/` | `HTTP 403: {"message":"token tok-AAAA\/BBBB+CCCC== is not allowed"}` |
   | secret `pa"ss\word-123`, standard JSON | `HTTP 403: {"message":"client secret pa\"ss\\word-123 is not allowed"}` |

   The connection test's answer is clean, because it decodes the JSON first, but its log line (`ConnectionTestFailure.excerpt`) shows the same escaped value. After a 403 the token is still valid. This breaks acceptance criterion 3 and the spec
   scenario "An error body that echoes the secret". The existing spec misses it because its secret `s3cr3t-Va:lu+e&%` and tokens hold no character that JSON escapes.

   Required:
   - Redact, for each value (the token, the secret, its form-encoded spelling, the Basic value), its JSON-escaped spelling as well, both with `/` left alone and with `/` as `\/`. Add the token's form-encoded spelling too; only the
     secret has one today. Building the spellings where the values are attached (`RestTokenRedaction.attach`) covers the error text and the test's log line together, and nothing more needs to be cached.
   - Extend "keep the secret and the token out of everything when the API echoes them" with a secret and a token that contain `"`, `\` and `/`, echoed in both escaped forms, and scan answers and logs for the escaped spellings. Show it red first.
   - Update the list of spellings in `design.md` D3 (and `docs/secrets-inventory.md` if more is kept in memory).

### Non-blocking notes

- In the edit form the secret's hint still says "The credential is never shown after creation" under the label "Client secret". "The client secret is never shown again" would match.
- On the completion page, "Helio will send this secret to ..." comes before the field it refers to and is separated from the first sentence by a larger gap than the rest of the card's text. It reads well enough.
