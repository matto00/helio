## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed commit `689a1b9016f9d378578ec6f09247d412d4e27b2b` against live base `538c5bc97a241da7bc99f8e9daf24ef0a9c788b7`.

This report was shortened after the verdict: change request 1 now states only the guarantee to add. The verdict is unchanged.

### What I verified (with evidence)

- **Whole production diff read** (backend, frontend, `helio-mcp`, schemas, docs) with the code it calls: request issuer, error texts, connection test, pinned exchange, completion.
- **Specs run by me**: 96 suites, 1,002 tests, 0 failed (this change's specs, REST driver, paging, retry, connection test, Google Sheets, BigQuery, connector, completion and credential specs, and my race probe).
- **Other gates run by me**: Jest for the connector features (17 suites, 135 tests), both typechecks, and `e2e/hel595-oauth-client-credentials.spec.ts` in the running app: all passed. Not repeated: lint, format, schema and hygiene checks;
  `evaluation-4.md` gives their exit codes.
- **Change request 1 of `skeptic-final-1.md`: fixed.** The error text, the test message and the log excerpt are redacted for every spelling it measured, with red runs.
- **Where the secret can be sent: sound.** A throwaway probe raced, on one Connector at a time, three re-keys, eight patches and eight reads (40 rounds), over real sockets, with a third of the API answers a `401`.
  - 44 re-keys were applied and 76 refused. Every one of the 87 token requests carried the secret that belongs to that token URL, and every one of the 359 API requests carried the token that belongs to that host.
  - A change to `none` that also moves the base URL, raced with a re-key and reads: the new host never received an `Authorization` header, and the bound secret was gone. That change won the race only 2 times in 30, so this part is a small sample.
- **Design D3 amendment: sound.** What is kept, for how long and why are stated and match the code. Decoding the text and searching it literally is a better rule than a list of spellings. The limits it names (three or more layers, HTML entities, a mix of
  encodings) are acceptable: each is far from what an API does with a token.
- **Reads of the other auth types: unchanged.** The first attempt makes the same call with the same limit and reservations. The read's time limit starts when the first request is sent, so creating it earlier changes nothing. Only a token marked as cached can cause a
  repeat, and no other type has one. Requests without protected values keep the old replacement code.
- **UI, looked at in the running app** (1440 and 390 px, light and dark, beside a bearer Connector's forms and completion page): no overflow, no console or page error. Shared fields, the create form's spacing, the app's disabled style for fixed values, and
  equal quality in both themes. The completion page names the token URL's origin and the client ID.

Evidence: `.concertino/runs/HEL-595/evidence/.concertino/scratch/HEL-595/skf2/` (probe output and specs, `M-light-b.png`, `M-light-p.png`, `M-dark-p.png`).

### Acceptance criteria

| # | Result |
| --- | --- |
| 1, 2, 4, 5, 6, 7, 8 | Met: code read, specs and the probe above |
| 3 | **Not met** until change request 1 is done |

### Verdict: REFUTE

### Change Requests

1. **Outbound replies must never be quoted in the log.** Required: a client setting that switches the HTTP library's header warnings off for outbound connections, a spec at the production log level, and the same for the library's line about a
   reply it cannot read.

### Non-blocking notes

- `RedactionMatcher`: a protected value made only of U+FFFD has no bytes, and the search then fails with an index error. Dropping such values would close it.
- `red-run/mutation-10-unicode-branch.txt`, `mutation-11-backslash-branch.txt` and `mutation-12-percent-branch.txt` test code that is gone; deleting them avoids confusion.
- In the edit form the hint "The credential is never shown after creation" stands under the label "Client secret"; "The client secret is never shown again" would match.
- On the completion page the gap between the two sentences is larger than the card's other text spacing.
