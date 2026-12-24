## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed commit: `8a71ff8b56dbb5cd717d34901a22afbe3a022139`. Base (resolved live): `33b8fb18a42ce782f08d3cf7f3623eda7dee9ca6`; `origin/main` has no commit the branch lacks.

### Phase 1: Spec Review — PASS

- All 8 restated acceptance criteria are met. Constraints C1-C9 are honoured, with the C6 exceptions judged below.
- **V169** only widens the CHECK: V168's list plus `'s3'`. The live constraint on the lane DB matches. V168 is the highest migration on `origin/main`.
- **Ambient credentials (D8, P3)**: proven through the real key-load path (real repository, real decryption, embedded Postgres) with env vars, a shared file and metadata endpoints present. Missing, undecryptable and malformed keys are refused and the stub sees zero requests. Each leg has its own committed red mutation on the "stub sees no request" assertion. No SDK, and no environment or file read on the path.
- **Signing (P1, P2)**: two external known-answer vectors. The stub verifies with its own HMAC chain over the received raw target and Host, and refuses a wrong secret. Five red mutations.
- **Secrets (P4)**: the leak spec has a positive control and a red mutation. In the running app, none of the owner-tier and free-tier responses I captured contained the key id, the secret or `credentialId`.
- **Flag gating**, checked in the running app after moving the owner to the free tier: tile gone; create, infer, test and config edit `403 FEATURE_OFF`; preview and refresh `422` with the "turned off" text; rename `200`; delete `204` and the credential row gone. The engine read is covered by `S3SourceServiceSpec`; a scheduled run uses that same engine and driver gate (read in code, not run).
- **HEL-2238 merge**: the hunks in `SourceService` and `DataSourceRepository` are additive and disjoint.
- **Contracts and docs**: schemas, fixtures, the API-contract and env-var skills, `docs/feature-flags.md` and the connectors README are updated. `openspec validate --strict` passes.

Issues: none blocking. D13 asks for shareable GCS form parts to be reused; see Phase 2.

#### Security finding (GuardedObjectFetch deadline): FIXED, accepted

- One timer covers connect, TLS, headers and body for both `get` and `head`. It aborts a kill switch on both directions of the pinned transport. The answer comes from the stream ending, so the permit is released after the abort, not by the timer.
- The specs use real sockets: silent server, trickled headers, trickled body, part-way declared and close-delimited bodies, TLS handshake. They assert the typed failure, the server seeing the close, and the permit being free. Red on the old code; the timer-only mutation is red on the close assertions.
- Egress guard, pinning, SNI, certificate host check, Host (with IPv6) and `Raw-Request-URI` are preserved and tested. `GuardedObjectFetchSpec` is byte-identical to its state at `45615bcc5`.
- **Trade (one connection per request, no pool retries, GCS too)**: acceptable. The cost is one extra TLS handshake per read, and large reads run one at a time. The pool's retries were what stretched a silent host to 184 s. I found no leak and no way to abort a completed success: every outcome cancels both timers and shuts the switch, and close is asserted after success, non-2xx and over-cap.
- **Untested 5 s last resort**: acceptable. It is the one path that could free a permit on a timer, but it needs a stream that does not end after its abort. The alternative is a permit held for good. It logs at ERROR.
- **DNS**: `validateAndResolve` runs before the timer starts, so name resolution is outside the deadline. This is the existing shared guard. The `HEAD` resolves first, outside the permit, and the JVM caches the answer, so I do not see it holding the permit. Not a change request.

#### Edited GCS assertion "D6 (a)": ACCEPTED on its merits

I judged this without relying on any approval label.

1. The surviving invariant (work that cannot be aborted keeps the permit) has its own spec, `ObjectStorageLatePermitSpec`, with a red mutation.
2. The changed test keeps the stall and the deadline, and asserts the timeout message, the free permit and the close. It is red on the old fetch.
3. The part-way body cases exist.
4. The wording is updated.
5. The only other GCS spec edits are the scan-list entry and the `'s3'` to `'not_a_kind'` literal.

Limit to know: this test stays green under the timer-only mutation, because its stall ends at 1.5 s and the connection closes anyway. The teardown is proven by `GuardedObjectFetchDeadlineSpec`, not by this test.

#### Run-log label

The ruling recorded as `answer_source: human` was given by the coordinator session, not the owner. Nothing in this evaluation counts it as owner approval, and no check I ran passes because of it. The PR body must list the edit and say who ruled.

### Phase 2: Code Review — FAIL

Gates I ran on this commit:

| Gate | Result |
| --- | --- |
| S3, GCS, object-storage, connector, brand, flag and config-edit specs | 364 passed, 36 suites |
| `com.helio.services.sources.*` | 724 passed, 3 canceled, 74 suites |
| `api.routes.sources`, `persistence.sources`, `patchsets`, engine and teardown specs | 1246 passed, **1 failed**, in each of 3 runs (see below) |
| Frontend jest, sources and connectors | 925 passed, 101 suites |
| Typecheck, frontend build, `format:check`, eslint on the changed files | pass |
| Repository checks (schemas, openspec, spec-structure, scala-quality, migration-versions, no-credential-leak and 10 more) | 16 of 16 pass |
| e2e hel568, hel564, hel2181, hel2216 | 6 passed |

I did not re-run `testFull`. The executor's 9 saved shards read green (0 failed), with timestamps after this commit.

**The one failing test**: `DataSourceRoutesRowsAppendSpec`, "apply display name overrides to the committed DataType" (`None was not equal to Some("Identifier")`).

- It failed 3 of 3 times in my third selection of suites. It passed 3 of 3 alone, in 4 smaller mixes, and in the executor's full run.
- It is a REST create with a stubbed fetch. The branch does not touch that spec, the REST driver, `SchemaUnit`, `DefaultReadPools` or `CreateSourceEnvelope`, and no S3 suite ran before it.
- I read it as a test-isolation problem that depends on which suites share the JVM. The cause is **not proven**: a likely candidate is the per-user schema-unit slots, which are shared across the JVM.
- I could not run the same selection on `main` (no repo copies allowed), so "pre-existing" is an inference. It is not a change request, but watch the branch's CI, whose sharding includes this branch's new suites.

Issues:

1. **DRY**: `S3SourceForm.tsx:35-42` (`failureMessage`) repeats the body of the shared `frontend/src/services/extractErrorMessage.ts`, whose own comment asks new call sites to use it. `S3SourceForm.tsx:27-33` (`FORMAT_OPTIONS`) is a copy of `GcsSourceForm.tsx`'s list. Design D13 says to reuse such parts.
2. **Dead code**: `inferS3Source` (`dataSourceServiceS3.ts:19`, re-exported at `dataSourceService.ts:34`) has no caller, and neither does its `InferS3Response` type.

Clean: file sizes (none pushed past 400; `PipelineRunService.scala` stays at 400), type safety, error handling, input validation, imports.

### Phase 3: UI Review — FAIL

Checked in the running app at 1440, 1100, 768, 390 and 320 px. S3, Google Cloud Storage and BigQuery were compared side by side in both themes at 1440 and 390.

Works:

- The tile, form, field order, spacing and colours match the Cloud Storage form in both themes.
- Tab order is correct. Inline field errors, the test-connection failure, the server `400` and the "created, not yet read" state all show clearly.
- Both keys are cleared after a refusal and focus moves to the message.
- The only console message was the browser's own log of the deliberate `400`.

Issue:

1. **The S3 form's footer breaks on phones.** At 430, 390, 360 and 320 px, "Test connection" and "Create source" wrap to two lines: 36 px of text in a 32 px button, touching or crossing its edges. At 320 px "Cancel" starts 40 px left of the row and is cut off by the dialog. BigQuery wraps the row at 430 px and below and measures 18 px of text in every button at all four widths. The Cloud Storage form has the same defect on `main`.

Evidence:

- `/home/matt/Development/helio/.concertino/runs/HEL-568/evidence/.concertino/scratch/HEL-568/eval1/s3-footer-390.png`
- `sheet-dark-phone.png`, `sheet-light-phone.png`, `sheet-dark-desk.png` and `sheet-light-desk.png` in the same directory

### Overall: FAIL

The backend, the credential handling, the signing and the deadline fix are sound. The failures are three small frontend fixes.

### Change Requests

1. **Phone footer.** In `frontend/src/features/sources/ui/forms/S3SourceForm.css`, make the S3 form's `.add-source-modal__actions` row wrap at `max-width: 430px`, as `BigQueryForm.css:21-27` does (`flex-wrap: wrap; row-gap: var(--space-2)`). At 430, 390, 360 and 320 px every footer label must be on one line inside its button, and "Cancel" fully visible. Add a phone-width check of this to `e2e/hel568-s3-source.spec.ts`. The Cloud Storage form needs the same rule; covering both with one shared rule is recommended.
2. **Reuse, do not copy.** Delete `failureMessage` from `S3SourceForm.tsx` and call `extractErrorMessage(err, "Failed to create source.")` from `frontend/src/services/extractErrorMessage.ts`. Move `FORMAT_OPTIONS` to one shared module used by both the S3 and Cloud Storage forms, with no behaviour change.
3. **Remove dead code.** Delete `inferS3Source` and `InferS3Response` from `dataSourceServiceS3.ts`, and the re-export in `dataSourceService.ts:34`.

### Non-blocking Suggestions

- `SourceDetailPanel.tsx`: show the custom endpoint when there is one. A MinIO or R2 source now reads as plain `s3://bucket/key · region`.
- `GcsConnectorDriverSpec` "D6 (a)": the permit retake waits only 100 ms after the deadline answer. A longer gate wait, still under the 1.1 s left of the stall, would be safer on a loaded CI runner.
- `red-run/mut-p1b-*.txt` and `mut-p1c-*.txt` name a stub test ("signed for another region") that has since become the wrong-secret test. A one-line note would help a later reader.
- File the `DataSourceRoutesRowsAppendSpec` isolation failure. The selection that reproduces it: `com.helio.api.routes.sources.* com.helio.infrastructure.persistence.sources.* com.helio.services.patchsets.* *.InProcessPipelineEngine* *.PipelineCost* *.WorkspaceTeardown*`.
