## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed `5f8e947ed052f36244d01e7697db450ec5b6c66b` (PR #1584) against live base `20e0bbe360ca8c9fa855b3bf297072a3f6aa7034`, still the tip of
`origin/main` at the end of this review. V170 is still free there.

One narrow defect stops this. The rest held.

### The defect: a delivery holding U+FFFF is accepted, replaces good rows, and cannot be read back

A body of `[{"note":"a\uFFFFb"}]` (the six-character JSON escape, so plain ASCII on the wire), sent with a valid token to a source that held one good row:

| Step | Result |
| --- | --- |
| Delivery | `200 {"rowCount":1}`; the earlier row is gone |
| Preview | `500 Internal server error` (page shows the same) |
| Manual pipeline run | `422 Pipeline execution failed`, run stored as `failed` with no reason a user can act on |
| Next good delivery | `200`, and preview works again |

- **Reproduced** twice with a value and twice with a column name. Control: the same steps with U+FFFE, U+0001 and U+202E give `200` everywhere.
- **Only this character.** One value holding every other BMP code point except U+0000 and the surrogates was delivered and previewed back unchanged.
- **Cause.** spray's parser uses U+FFFF as its end-of-input mark. The escaped form gets through `WebhookPayloadReader.parse`, `compactPrint` then
  stores the raw character, and every later parse of the stored text fails ("Unexpected end-of-input", server log). A raw U+FFFF in the body is
  already a `400`.
- **The root selector has it too.** Create with `"a\uffffb"` answers `201`. `WebhookConfigCodec.decode` cannot parse the stored config, so the
  selector is silently dropped: the list shows `config: {}`, and a body that does not match the selector is accepted.

It breaks the spec's "a delivery replaces the rows whole or changes nothing", and "preview and a pipeline run read exactly the one row". It is the same class of input that `storableText` exists to refuse,
sent by an outside system the owner does not control. It leaks nothing and does not reach another source or user.

### What I verified (with evidence)

Live server on 6036/8943, database `helio_hel604`, `webhookSource=owner` for my run only.

**Password reset, live (not done in round 1).** Reset link seeded as a hash, confirmed over HTTP.
- A reset while a delivery's body was being sent: that delivery got `401`. Afterwards both of the user's tokens got `401`, none was left in the table, and the rows were kept.
- Another user's token still worked. The old session could not create a token (`401`). The audit row says `webhookTokensRevoked: 2`.
- Eight rounds of a reset racing six token creations and a delivery: no token created before or during the reset worked afterwards.

**Refusals, retried.** 24 of 26 raw-socket cases gave one identical `401`. The other two are those round 1 explained (tab after `Bearer`, control byte).
Median time 0.87 ms for a known and an unknown id. The ingest token opened none of six other routes.

**Bodies.** 44 hand-made bodies and 420 random ones: no `500` from the ingest endpoint itself, none over 0.1 s, and for the hand-made ones rows and columns
unchanged after each refusal. Rotate, revoke and delete during a body each gave `401`; the control gave `200`. Stalled senders got `408` at 10 s, and
another user's delivery took 0.03 s beside 48 of them. 12 deliveries at once left one whole payload.

**Run budget.** Three sources, eight pipelines, 295 deliveries in 240 s, all accepted. Auto-runs started 15 s apart, at most 5 in 60 s against a
limit of 10. All eight pipelines ran, four manual runs were admitted, and nothing was left pending or unarmed.

**What changed since round 1.**
- Selector: U+0000 is now `400`; empty, `a..b`, 201 characters and a number are `400`. U+FFFF is the gap above.
- Flag off: create and token creation `403`, a valid token gets the same `401` as a bad one, and preview, run, status and revoke still work.
  The page says deliveries are off and offers only Revoke. It looks right in dark at 1280 px and light at 390 px.
- Preview hook: a webhook source previews in the page, flag on and off.
- CI heap: only `backend-compile` changes. Its `.jvmopts` is written in that job; each leg writes its own. All 32 PR checks pass on this commit, 1 skipped.
- V170 spec: it migrates to V169, seeds rows, applies V170 and compares, as a non-superuser. It passed in my run.

**Gates I ran.**
- `testOnly *Webhook* *V170* *PasswordReset* *RlsPolicyGuard* *Debounce*`: 341 passed, 0 failed, 30 suites.
- e2e `hel604-webhook-source`, `hel1716-password-reset`, `hel2034-add-source-spacing`: 18 in the first run, 16 passed. The two `hel2034` failures were
  my setup: I had turned on only the webhook flag, and that suite needs the BigQuery tile. With the flags `e2e-backend.sh` sets, all 6 `hel2034` tests passed.
- I did not run jest, lint or the rest of the backend suite; for those I rely on PR CI and evaluation-5.

The server log held no `helio_whk_` text. Servers are stopped, and my 14 users and their rows are deleted.

Evidence (main checkout, `.concertino/runs/HEL-604/evidence/.concertino-sk/`): `ffff-preview.png`, `ffff-repro.py.txt`, `off-dark.png`, `off-light-390.png`.

### Verdict: REFUTE

### Change Requests
1. **Refuse U+FFFF wherever U+0000 is refused.** In `backend/src/main/scala/com/helio/services/sources/WebhookPayloadReader.scala`,
   `storableText` should also return false for `'\uFFFF'`. That covers names, values and the root selector, which shares the check.
   - Name the character in the `BadCharacters` message, in the spec's two lists (create's `rootSelector` and the delivery bounds) and in the
     api-contract skill if it lists them.
   - Tests, red first: a delivery with `\uFFFF` in a value, a top-level name and a nested name is the fixed `422` with the earlier rows
     still previewing; a create with it in `rootSelector` is `400`.

### Non-blocking notes
1. **Follow-up, BUG, minor, already on main:** a `dataset` source holding U+FFFF in a cell has the same fault (create `201`, preview `500`, run `422`). Only a signed-in user can do that to their own source.
2. The `reset during a body` and token-creation races above are not in a committed test as races. `PasswordResetWebhookSpec` covers the outcome; I ask for nothing more.
