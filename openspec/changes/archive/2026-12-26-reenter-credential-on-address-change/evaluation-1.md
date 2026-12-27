## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed at `8b9ab6d589f43f4c0871682536d127fe656dc8e0` against base `ca0b53247`.

### Phase 1: Spec Review — FAIL
Issues:
- Constraint C1 (neutral public text) is broken in one new test file; see change request 1. Everything else in the diff, the red-run
  files and the commit messages included, is neutral.

What holds:
- Every acceptance criterion is met. D2's six rules are implemented in the stated order (`ConnectorAddressWrites.scala:70-88`) and each
  rule and overlap has a route test. D3 (`409` with or without `baseUrl`), D4 (only named fields written, decided on the locked row),
  D5 (`403` for `PATCH` and `PUT`) and D6 match the code.
- D7 / `neighbours.md`: I checked the rows against the code. `CreateOnly`, the S3, GCS and BigQuery refusals, `joinUrl` (always a `/`
  between base and endpoint, and the base URL itself is never templated), the 2xx-only check, `RestPagedFetch` on the next page and on the
  probe, the reserved header names. The only writers of an existing row are `patch`, `rotate` and `repointPendingCredential`
  (filtered on `credential_id IS NULL`), as the file says.
- Spec deltas, API reference and README describe what the code does. Tasks match the diff.

### Phase 2: Code Review — PASS
Gates, all run by me:

| Gate | Result |
| --- | --- |
| `npm run lint`, `format:check`, `typecheck`, frontend build | all exit 0 |
| `npm test` | 1427 root and 13882 frontend tests passed |
| every `check:*` in the pre-commit hook | all exit 0 |
| 127 backend specs that name Connectors, two runs | 1176 passed, 0 failed, 4 cancelled |
| `services.sources`, `api.routes.sources`, `persistence.sources` packages | 1458 passed, 0 failed, 4 cancelled |
| `*Guard* *Budget* *Discipline* *Contract*` and `domain.connectors` | 2697 passed, 0 failed, 4 cancelled |
| `e2e/hel2274-*`, `e2e/hel1717-*` | 5 passed |

The three backend rows overlap. `sbt testFull` was not run as one command; the rest of the suite is left to CI. The cancelled tests I
looked up are measurement tests outside this diff that cancel themselves.

- **Locked write**: sound. The lock is owner-scoped and is the first statement; the origin, pending, token and secret decisions all read the
  locked row; the retired or replaced credential goes in the same transaction. The empty replacement is encrypted only when needed.
- **Concurrency tests**: they would fail without the lock. The committed mutation 4 covers only the rotation's re-check, so I removed both
  `FOR UPDATE` clauses in a scratch copy: the rename, path-change and rotation overlaps all went red, 3 failed and 30 passed
  (`.concertino/runs/HEL-2274/evidence/eval1/mut-nolock.txt`). The waiter probe makes each overlap deterministic.
- **Red run**: 22 backend and 12 jest failures on the unchanged code; the fakes show what each address received, so the assertion is on
  the wire. The three cases added later are disclosed.
- **Edited existing tests**: justified. The `ConnectorAuthChangeCredentialSpec` case now changes the path only, and the case it covered
  before has its own route test with the new result. The header and e2e edits follow from sending only what changed. The other two are
  the method rename.

Issues: none beyond change request 1.

### Phase 3: UI Review — FAIL
Checked in the running app on port 7706 (own browser): credentialed (`bearer`, `api_key`), no-auth and pending Connectors, light and dark,
at 1280 and 390 px, and the credentialed one also at 1440, 1100 and 768 px.
- Credentialed: the empty password field replaces the placeholder, names the new origin, Save is disabled until it is filled. Tab goes
  from Base URL to it. No-auth: no question, Save sends `{"baseUrl": ...}` and answers `200`. Pending: the message, Save disabled.
- A refused address keeps the form, the typed values and shows the server's message. No sideways scroll in any state. The only console
  line is the browser's own notice of that `400`.
- Live API: session `PATCH` move `400`, token `PATCH` and `PUT` move `403`, token path change `200`, with the documented messages.

Issues:
- Field spacing, change request 2. The missing gap is older than this change, as the executor said, but the new texts make it matter:
  each field starts exactly where the one above ends (measured 0 px). The two-line hint now touches "Advanced", and for a pending
  Connector the red message sits directly on the "Credential" label and reads as part of it (`evidence/eval1/wait-conn-390-light.png`,
  `cred-conn-1280-light.png`). The Add connector form already has the intended stack.

### Overall: FAIL

### Change Requests
1. `backend/src/test/scala/com/helio/domain/connectors/SecretDestinationSpec.scala:15-16`: the two example host names use a word that is
   not neutral (C1). Use a neutral name instead, for example `api.test.other.test` and `api.test@other.test`; the assertions stay the same.
   Also make sure the branch is squashed before it is pushed, so the old text is not in the public history.
2. `frontend/src/features/connectors/ui/EditConnectorModal.tsx:187`: give the edit form the field stack the Add connector form has
   (`display: flex; flex-direction: column; gap: var(--space-4)`, `CreateConnectorModal.css:3-7`). Use a class of its own or share that rule.
   Check that the modal still fits at 390 px with the credential field shown.

### Non-blocking Suggestions
- `EditConnectorModal.tsx`: tie the new hint and the pending message to their inputs (`hintId`/`errorId` on `FormField`, `aria-describedby`
  and `aria-invalid` on the `TextField`), so a screen reader hears where the credential will be sent. `FormField` documents this wiring.
- The added line in `red-run/` for the `PATCH` lock: my run above shows it red; a committed mutation 5 would keep that evidence with the change.
