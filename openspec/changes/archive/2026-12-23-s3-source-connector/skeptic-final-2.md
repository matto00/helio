## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed commit `ac299f4ef5aa6e71e6bee20416094e17097d63c9` (also the PR head). Base resolved live, and still origin/main at the end:
`240cfaa848dabe077eb39c7e36338f8ba74897d5`.
Evidence root: `/home/matt/Development/helio/.concertino/runs/HEL-568/evidence/.concertino/scratch/HEL-568/` (files `skf2-*`, `skf2/*`).

### What I ran myself

| Check | Result |
| --- | --- |
| sbt `testOnly`: S3, SigV4, GuardedObjectFetch, ObjectStorage, GCS, BigQuery, Sheets, flag, brand, registry, config-edit, same-hash specs | 644 passed, 0 failed, 68 suites (`skf2-sbt.txt`) |
| Frontend jest: sources, connectors, featureFlags, auth | 1292 passed, 144 suites (`skf2-jest.txt`) |
| typecheck, `format:check`, eslint on changed files, 7 repo checks (schemas, openspec, spec-structure, migration-versions, scala-quality, tokens, no-credential-leak) | all exit 0 |
| `openspec validate --specs --strict` | 628 passed |
| Running app, only `googleSheets` on | `skf2/sheetsonly.txt` |
| Running app, only `s3Source` on | `skf2/s3only.txt`, `skf2/s3only2.txt` |
| CI on this head, when last read | 30 passed (all backend legs included), 1 skipped by design, `e2e (5)` still running |

Not run by me: `testFull` and Playwright. CI covers both. `e2e (5)` must finish green before merge.

### The merge: nothing lost
- I regenerated the conflicts (`git show --remerge-diff`, `skf2-remerge.txt`) and read every resolution. The only non-conflict edit is in
  `S3SourceForm.test.tsx`.
- Every line either side added since the merge base, checked against the merged file: each one that is missing verbatim is a list, map or comment
  both sides extended, and the merged text holds both entries. No line removed by a side came back.
- The `S3SourceForm.test.tsx` change is right. BigQuery's tile is now flagged, so it no longer proves the server's list was applied; an unflagged
  marker brand does.
- `6e3d04c0a` removed one test that only read a file in the change directory. The generic icon and "no third-party mark" stay tested.

### The four flags
- Code: `onFor = Set()` for each; own readiness entry, off message, `isLimitError` entry, refusal, brand `feature`, client `feature`, config-edit
  check. The three keyed sources each have an owner gate on the driver, wired to their own flag.
- Live, closing the two gaps evaluation-5 named:
  - `googleSheets` alone: only its tile is added, status 200; S3, GCS and BigQuery create, infer and test all `403 FEATURE_OFF`.
  - **Scheduled runs** of stored S3, GCS and BigQuery sources with their flags off: each run `scheduled / failed` with its own "turned off" text.
  - Same sources: preview and refresh 422, config edit 403.
- `s3Source` alone: only its tile is added; the other three answer 403.

### Archived specs against the code
- All three merged into `openspec/specs` whole. Order (`gcs`, `s3`, `google_sheets`), 10 registry kinds, `access_key` auth, endpoint, key and
  region rules, HEAD then GET with `If-Match`, 15 s deadline, one credential row: each matches the code.
- HEL-2252's `bigquerySource` requirements are intact next to them.

### V169
main's highest is V168. V169 re-adds the CHECK with V168's nine values plus `'s3'`.

### Highest-risk parts, read by me
- **Credential isolation:** the key comes only from the request body or `decryptForUse(credentialId, ownerId)`. A missing, undecryptable or malformed
  key ends in `open`, before any request. The ambient spec uses the real key-load path and asserts on recorded requests.
- **Signer:** canonical request, scope, key derivation and single-pass path encoding are correct. The signed host comes from the same URL parse
  that is sent, and the target goes out verbatim.
- **Endpoint (SSRF):** loopback, `localhost`, IPv4-mapped and decimal and hex forms of 169.254.169.254, link-local, 10/8 and the GCP metadata name
  are refused; http, user info, path, query, fragment and CR/LF are 400. Address pinned, redirects not followed. See note 1.
- **Deadline and permit:** the timer only aborts; the result comes from the stream ending, so the permit is released after the read is over. The
  outcome is fixed before cleanup, so a success cannot be aborted. Every path closes its connection, seen by a socket server in the specs. Losing
  the pool costs a handshake per request and removes the retries that caused the 184 s hold: a good trade. The untested 5 s last resort is
  acceptable: it only bounds a stream that ignores its abort, and logs an error.
- **Redaction:** with marker keys, no create, list, preview, sample or refusal body carried either key or a `credentialId`; a wrongly typed key field
  was not echoed. The backend log had 0 hits for both markers and for `AWS4-HMAC`. Deleting the source removed its credential row (1 to 0).

### Edited assertion "D6 (a)" and the run-log label
Accepted on its merits. The old assertion required the defect (permit busy after the deadline on a stalled response). The new one keeps the stall
and requires a free permit and a closed connection. The rule it protected has its own spec, red under release-on-timer. The label
`answer_source: human` on escalation 262b82 is wrong: the driver ruled, not the owner. I gave it no weight and nothing here rests on it.

### PR body
True and complete on what matters: flag off, no ambient credential, the GCS behaviour change, the edited assertion and who ruled, the mislabelled
record, skipped hooks, limits. The 14,888 / 0 / 23 count matches the shard logs.

### Design
Looked at the S3 form in light and dark at 1440 px and dark at 390 px (`skf2/s3-*.png`), and at the earlier footer and detail captures of the same
UI code. Same tiles, fields, hints and spacing as the sibling forms, tokens only, both themes sound.

### Verdict: CONFIRM

### Non-blocking notes
1. **Shared egress guard, already on main, not changed here:** `ContentSourceSupport.isBlockedAddress` does not block `100.64.0.0/10` (carrier-grade
   NAT, also used inside some clouds) or NAT64 `64:ff9b::/96`, which can embed 169.254.169.254. Both were dialled in my probe and timed out on this
   machine. REST, URL and SQL sources share the guard, and S3 returns only fixed messages, so this PR adds little. It deserves its own ticket, with
   a check of whether production can route either range.
2. The host lookup runs before the request deadline, as the PR body says. Include it in the REST deadline ticket.
3. A host name that does not resolve reads "The S3 endpoint is not allowed". "Not allowed or could not be found" would be clearer.
