## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed commit `ed4563fa743d1d75c0e83c7ad05a7019039b08a2`; base resolved live `4d3988e12b438b0486e7216ebd26f565c5e656e9`.
Evidence root: `/home/matt/Development/helio/.concertino/runs/HEL-568/evidence/.concertino/scratch/HEL-568/` (files `skf1-*`).

### What I ran myself

| Check | Result |
| --- | --- |
| sbt `testOnly` over S3, SigV4, GuardedObjectFetch, ObjectStorage, GCS, same-hash, registry, brand, auth-type, flag specs | 301 passed, 0 failed, 32 suites (`skf1-sbt-focused.txt`) |
| Frontend jest, `features/(sources or connectors)` | 926 passed, 101 suites |
| typecheck; eslint on changed files; `format:check`; checks tokens, openspec, schemas, scala-quality, migration-versions, no-credential-leak | all exit 0 |
| Playwright hel568, hel564, hel2181, hel2216 on 6010/8907, `s3Source=owner` | 6 passed (`skf1-e2e.txt`) |
| My own API and browser script against the running app | `skf1-ui.txt` (first part), `skf1-ui2.txt` (complete) |

Not run: `testFull` on the merged tree. CI must be green before merge.

### Credentials
- Only two key sources exist: the create/infer/test body, and `credentialRepo.decryptForUse(credentialId, ownerId)`. Missing, undecryptable
  and malformed keys each end in `open`, before any request. No SDK, no env, file or metadata read in the S3 path (read in full).
- `S3NoAmbientCredentialsSpec` uses the real key-load path. The three committed leg mutations are really red for the right reason: the stub
  records the ambient env id, the file id, and the `GET /creds`.
- Live: no response carried my marker key id or secret (create, list, preview, refresh, rename, config edit, 20+ refusals), including a
  wrongly typed `accessKeyId`. `credentialId` was not in the create, list or preview responses. The backend log had 0 hits for either marker or `AWS4-HMAC`.
- Owner delete removed one credential row (3 to 2).

### Signer and wire target
- Canonical request, scope and key derivation read line by line; the AWS S3 GetObject vector and get-vanilla pass. The stub recomputes SigV4
  from the raw target and received Host and refuses a wrong secret, so it is not a rubber stamp.
- CR/LF, `+`, `%`, `//`, UTF-8 keys are encoded before they reach `Raw-Request-URI`: no header injection.

### Endpoint as an SSRF surface
Live, all refused: 127.0.0.1, localhost, `[::1]`, `[::ffff:127.0.0.1]`, 2130706433, 0x7f000001, 127.1, 10.0.0.1, 0.0.0.0, 169.254.169.254,
`[fd00:ec2::254]`, `LOCALHOST:443`; and as 400: http, ftp, user info, path, query, fragment, CR/LF. Bucket and region charsets cannot alter
the host. Address pinned, 3xx never followed, non-2xx body cancelled. Certificate host check has a positive and a negative test. Any port is
allowed on a public address, as for REST sources.

### The deadline fix (security finding): closed
- One timer aborts a kill switch on the byte stream under TLS; the result comes from the stream ending. So the permit returns after the read
  has ended, not on the timer. Red on the old code, and the timer-only mutation is red on "server sees the close".
- Closed on success, refusal, over-cap and abort: kill-switch shutdown in `onComplete` for every outcome, each observed by a socket server.
- A success cannot be turned into a failure by the cleanup: the outcome is fixed before `shutdown`.
- Concurrent reads: each request has its own kill switch and promise, no shared state. The lost pool means one more handshake per read
  (two requests per read) and no retry. That is the right trade: the pool's retries caused the 184 s hold.
- The untested 5 s last resort: accepted. It fires only if an aborted stream never ends, bounds the wait, and logs at error. In that case the
  permit could return early, once, by at most one capped body. A test would need a stream that ignores its own abort.
- Slow DNS: the lookup is synchronous and runs before the timer starts, so this deadline does not bound it; the caller is still answered by
  the driver's own 15 s expiry. The GET's lookup, the one under the permit, follows a HEAD lookup of the same host and is normally served
  from the JVM address cache (no override in the repo), so it is not a practical way to hold the permit. See note 1.

### Flag
Live with the flag off: create, infer, test 403 `FEATURE_OFF`; brand absent; preview and refresh 422 "turned off"; config edit 403; rename 200;
delete 204. Runs and scheduled runs go through `EngineSourceLoadOps` to the driver's owner gate, which is before the key load and fails closed.
Infer, sample and test share that gate. `onFor = Set()`.

### V169
Drops and re-adds one CHECK with V168's nine values plus `'s3'`; live constraint read back and matches. V169 is still free on origin/main.

### Existing assertions edited (all of them)
| Test | Judgment |
| --- | --- |
| `GcsConnectorDriverSpec` D6 (a) | Accepted on its merits. The old assertion (permit stays BUSY on a stalled response) WAS the defect. The new one keeps the stall and is red on the old fetch at the permit retake. The real invariant (work that cannot be aborted keeps the permit) moved to `ObjectStorageLatePermitSpec`, red under release-on-timer. |
| `GcsSourceServiceSpec` rejected kind `'s3'` to `'not_a_kind'` | Correct: `s3` is legal now. |
| `GcsNoAmbientCredentialsSpec` scan list | Additive, strengthens the guard. |
| `FeatureFlagPayloadConsistencySpec`, `FeatureFlagSheetsRoutesSpec`, `hel2216`, `me-*.json` | Exact maps gain `s3Source`; still exact. |
| `ConnectorRoutesSpec`, `ConnectorRegistrySpec`, `ConnectorAuthTypeSpec`, `ConnectorBrandRegistrySpec`, `connectorBrands.test.ts`, `SourceBrandPicker.test.tsx`, `hel2181` | Exact lists and counts gain one entry; still exact. |
| `SourceSameHashRequestRoutesSpec` | Test-only: consumes the reply so the create gives back its schema slot. No assertion weakened; red and green pair runs show the leak in another suite. Sound to include. |

I gave the run-log label `answer_source: human` on escalation 262b82 no weight. The text of that record itself says the driver ruled. Nothing in
this verdict rests on it.

### Design (looked at, both themes, 1440 and 390 px)
The S3 form matches the Cloud Storage form: same fields, hints, spacing, tile state and tokens. Footers of the three cloud forms keep one row on
desktop with the message under its button; on a phone the message takes its own line. No console errors. `skf1-s3-light-1440.png`,
`skf1-gcs-light-1440.png`, `skf1-end-S3-1440.png`, `skf1-end-S3-390.png`, `skf1-detail-dark.png`.

### Verdict: CONFIRM

### Non-blocking notes
1. Host lookup is outside the request deadline and blocks a dispatcher thread while a user's nameserver is slow. REST has the same pattern on
   main. Add it to the REST deadline ticket the coordinator is filing.
2. A host name that does not resolve reports "The S3 endpoint is not allowed". A typo then reads as a policy refusal. Suggest "not allowed or
   could not be found".
3. At 1440x900 a long connection-test error opens below the fold of the scrolled dialog (16 of 45 px visible) in all three cloud forms. The
   component and this growth are on main already; scrolling the message into view would fix it.
4. The PR body must list the edited D6 (a) test and say the driver, not the owner, ruled on it.
