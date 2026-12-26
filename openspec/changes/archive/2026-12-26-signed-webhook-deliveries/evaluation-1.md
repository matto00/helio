## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit: `6f71cb3374ec7591af32c4ee351021119dea5975`, against base `92dcc42bf` (still the tip of `origin/main`; V170 is
its newest migration, so V173 is free).

### Phase 1: Spec Review — FAIL

Issues:

- **AC2, constraint C2, design D3 step 4 are not met: response time tells a stranger that a signed source exists.** See
  change request 1. Everything else in the plan is present and matches the code.

Checked and in order: AC1, 3, 4, 5, 6 (apart from the UI defects below), 7 (HEL-604 specs changed only by constructor
arguments; the flag has no tier) and 8; C1, C3 to C7; tasks all done; schemas, API contract, env-var, secrets and
user-reference docs updated; password-reset audit and notice.

**Amendment D4a, which no design review has seen.** The reasoning holds and the code does what it says.

- Slot released at verification; bytes then counted against the owner; both releases happen once on every outcome. The code
  and its specs cover the 401, busy and stored paths.
- The numbers are right: 200 sources x 30 = 6,000; 12,000 users at one event per two minutes = 6,000; 8 MiB / 64 KiB = 128;
  4 slots / 0.74 ms = about 5,400 a second, and 4 / 40 ms = 100 a second, the budget.
- "No budget for failures" is sound: a stranger can make GitHub send the failures.
- The budget is chosen from the request alone, so it leaks nothing.
- One residual is not written down (suggestion 1). It is no worse than the 4-network residual D4 already accepts.

### Phase 2: Code Review — FAIL

Gates, all run by me on this commit:

| Gate | Result |
| --- | --- |
| `npm run lint`, `format:check`, frontend `typecheck`, `build` | pass |
| `npm test` | pass: 1,427 + 13,927 tests |
| `sbt testFull`, in 10 shards | pass: 15,845 tests, 0 failed |
| `check:schemas`, `scala-quality`, `openspec`, `spec-structure`, `tokens`, `migration-versions`, `no-credential-leak`, `e2e-types`, `api-url-guard`, `eslint-ts-rules`, `e2e-user-cleanup`, `precommit-ci-parity` | pass |
| Playwright `hel2271` and `hel604` specs | pass: 7 of 7 |

Issues:

- Timing oracle, and no test that would catch it (change request 1).
- Inline fully-qualified name (change request 5).

### Phase 3: UI Review — FAIL

Flag on for an owner-tier user on the lane database, dark and light, at 1440, 1280, 1100, 768 and 390 px, with deliveries
signed by my own script. Ping, stored, refused, limited, stale and wrong-signature deliveries all behaved as specified. The
detail page has no overflow at any width, matches the token source's page, and keeps focus correctly through replace,
Escape and confirm. The only console errors were the requests I made fail on purpose.

Issues: the sender control overflows on phones (change request 2); two wrong or unsuitable error texts (3 and 4).

### Overall: FAIL

### Change Requests

1. **Run the HMAC for every signed request, whether or not the source has a secret.**
   `backend/src/main/scala/com/helio/services/sources/WebhookSignedIngestService.scala:107`.
   `mine.filter(_ => scheme.matches(presented, secret, body))` never calls `matches` when `mine` is `None`. So an unknown id, a
   source of the other service, a token source and a source without a secret all skip the HMAC, and the `unknowable` key is
   never used for them. D3 step 4 promises "Then one HMAC" for all of these, and the risks section says a found row costs only
   microseconds more.

   Measured on the running server: one wrongly signed body of 2,097,000 bytes, 400 requests per target, interleaved in random order.

   | Target | p10 | median | p90 |
   | --- | --- | --- | --- |
   | existing GitHub source | 1.861 ms | 2.081 ms | 2.970 ms |
   | unknown id | 0.920 ms | 1.056 ms | 1.894 ms |
   | Stripe source, GitHub header | 0.936 ms | 1.089 ms | 1.814 ms |
   | token source | 0.918 ms | 1.064 ms | 1.884 ms |

   An earlier run gave the same gap (2.536 against 1.565 ms). Evidence:
   `/home/matt/Development/helio/.concertino/runs/HEL-2271/evidence/.concertino/scratch/HEL-2271/eval-timing.txt`.

   Fix: compute the match first, for example `val matched = scheme.matches(presented, secretOf(mine), body)`, then
   `mine.filter(_ => matched)`. Add a test that fails on today's code by showing that the HMAC runs for an unknown id, an
   other-service source and a source with no secret (count the work, do not assert on time), and list it with the
   mutations. Repeat the timing measurement and record it in `measurements.md`.

2. **The "Who sends the data?" control does not fit a phone.**
   `frontend/src/features/sources/ui/forms/WebhookSourceForm.tsx:105`. The three options need 310 px and cannot shrink or
   wrap. The Stripe option passes the control's right edge by 1 px at 390 px (which also removes the 4 px inner gap), 16 px at
   375, 31 px at 360 and 71 px at 320. At 360 the dialog cuts the selected option off. Evidence:
   `/home/matt/Development/helio/.concertino/runs/HEL-2271/evidence/.concertino/scratch/HEL-2271/eval-shots/seg-360.png`.
   Fix it for this form at 390, 375 and 360 px: shorten the first label, or let this control wrap or stack on narrow screens.
   If the shared `SegmentedRadioGroup.css` changes, check its other users. Extend the phone check in
   `e2e/hel2271-signed-webhook.spec.ts` to assert that every option lies inside the control at 360 px.

3. **A signed source's page says "Failed to load the token status."**
   `frontend/src/features/sources/ui/webhook/useWebhookTokenStatus.ts:23`. A signed source has no token, and the loading label
   next to it already says "signing secret". Use a text that is right for the kind of source, and assert it in
   `SignedDeliverySection.test.tsx` ("shows a loading state, then an error with a retry" checks only the Retry button).

4. **A mistyped Stripe secret shows the user an API instruction:** `Send {"secret": "..."} with the signing secret Stripe
   shows for this endpoint: ...`. The text is `SecretPolicy.Pasted`'s refusal,
   `backend/src/main/scala/com/helio/services/sources/signing/WebhookSignatureScheme.scala` (`StripeSignatureScheme.secretPolicy`),
   shown by `SigningSecretControls.tsx`. Evidence:
   `/home/matt/Development/helio/.concertino/runs/HEL-2271/evidence/.concertino/scratch/HEL-2271/eval-shots/stripe-badsecret.png`.
   Reword it so it is right for both readers, for example "The signing secret must be the one Stripe shows for this endpoint:
   it starts with whsec_ and is at most 255 characters". It must stay fixed text that quotes nothing.

5. **Inline fully-qualified name** (CONTRIBUTING.md line 70):
   `backend/src/test/scala/com/helio/api/routes/sources/WebhookSignedExposureSpec.scala:176`, `new java.io.ByteArrayOutputStream`.
   Line 14 already imports from `java.io`; add it there.

### Non-blocking Suggestions

1. State one more D4a residual in `design.md`: the owner cap is a quarter of the pool, so four owners whose verified
   deliveries wait at their caps fill all 32 MiB, and other signed deliveries get `503` meanwhile.
2. A verified delivery refused by the owner cap (`WebhookSignedIngestService.scala:85`) is refused before the per-source limit
   is counted, so each one writes `last_result`, bounded only by the 6,000 a minute per address. The `429` note is limited to
   one write a minute; the same guard would suit this one.
3. For Stripe the notice reads "Events were lost." and then says Stripe retries for up to 3 days. The spec asks for the
   sentence, but it is only true for GitHub. The final reviewer may want per-service wording.
