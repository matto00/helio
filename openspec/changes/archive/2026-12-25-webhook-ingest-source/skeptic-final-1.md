## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed `32a8b6a5aab165bbfb8a18a1a032fd48c08ec336` against live base `6f3ac786c23fb7e140d53b4ec284b85da5b6619a`, still the tip of
`origin/main` (`git ls-remote`, end of this review). V170 is free there (last is V169).

### What I verified (with evidence)

Live server on 6036/8943, database `helio_hel604`, `webhookSource=owner` for my run only. Scripts are in the lane scratch folder, `skfinal/`.

**A stranger.**
- 24 of 26 raw-socket cases gave one byte-identical `401`, `Date` aside: no token, wrong token, unknown or garbage id, another source's
  token, a dataset's id, a PAT, token in the query, cookie only, brackets, quotes, curly quotes, wrong type, 3 MiB declared, gzip, `Expect`.
- The other two are not leaks. A tab between `Bearer` and a VALID token is accepted. A control byte in the header is Pekko's own `400`,
  before any route, so it cannot depend on the source.
- Other methods answer the same for a real and an unknown id. Timing over 300 pairs: median 0.81 ms (real id), 0.80 ms (unknown).

**A holder of one token.**
- The token gets `401` on six other routes, including `/api/hooks/run`, and `401` on the owner's other source and on another user's.
- About 45 bodies: no `500`, nothing over 5 s, and the stored rows and columns were unchanged after every refusal.
- Exponents of 1e200000 and 1e2147483647 are stored, previewed and run without a failure or a slowdown.
- Stalled senders get `408` at 10.0 s. With 48 stalled connections on 12 sources of one owner, another user's delivery took 0.02 s.
  Afterwards, and after 20 aborted bodies, the same owner delivered at once: no capacity was kept.
- 12 different deliveries at once: all `200`, one stored payload, and its rows and columns belong to exactly one of them.

**Token life.**
- Rotate, revoke and delete while a body is being sent each give `401`; the control gives `200`. Eight creates at once leave one
  working token. A logged-out session cannot create one. A PAT gets `403` for create and revoke. Another user gets `404` for all three operations.
- Password reset: read in the code (same transaction, `users FOR UPDATE`), and `PasswordResetWebhookSpec` passed in my run. Not done live.
- The server log held no `helio_whk_` text after 189 stored deliveries and the malformed-header cases. The list, status and audit
  responses held neither token nor hash.

**Auto-runs.** One source, six pipelines, a delivery every 2.2 s for 200 s (91 of 91 accepted). Runs started 15 s apart, never more than 4
in 60 s. Every pipeline ran, a manual run was admitted, and each pipeline ran after the last delivery. Nothing was left pending or unarmed.

**Dataset writes.** The `upsertDebounce` change only affects rows a delivery armed; other rows keep the old expression. The existing
debounce specs are not in the diff and pass.

**V170.** The committed spec migrates an empty database, so I ran the whole chain by `psql` as a non-superuser, non-BYPASSRLS schema owner, with
200,000 `data_sources` rows and 50 debounce rows (25 claimed) in place before V170. It applied in about 25 ms, the check constraint is
validated, and no row changed. The old revision's insert form still works afterwards. Insert and cascade delete work as that role. That database and role are dropped.

**Flag off.** Without the override: no tile, create and token creation are `403 FEATURE_OFF`, and a delivery with a VALID token gets the
same `401` as a bad one. Preview, run, status, revoke and delete still work.

**UI, looked at in dark and light at 1280 px, and light at 390 px.** It matches its sibling screens and uses tokens and shared components. A
new token is gone from the page after leaving and coming back, and is in no storage or request URL. The only console error was the `401`
of the signed-out start page. Evidence:
- `.concertino/runs/HEL-604/evidence/.concertino-sk/active-light.png`, `none-dark.png`, `active-light-390.png` (main checkout)

**Gates I ran.**
- `testOnly *Webhook* *V170* *AutoRun* *Debounce* *RlsPolicyGuard* *PasswordReset*`: 397 passed, 0 failed.
- Frontend jest: 13,851 passed. `lint`, `typecheck`, `format:check`, `check:schemas`, `check:openspec`, `check:scala-quality`: exit 0.
- I did not run the rest of the backend suite or any e2e spec; for those I rely on evaluation-3 and the executor's logs.
- I read four of the executor's mutation logs (path id, flag, token re-check, hash log). Each shows the intended test failing.

**Acceptance criteria:** AC1 to AC6 are met, by the evidence above.

### Verdict: CONFIRM

This is a verdict on the change, not permission to merge. The lane brief, constraint C7 and `AGENT_MERGE: false` all say no agent merges
this ticket. The orchestrator has to settle that before an auditor acts.

### Non-blocking notes
1. **BUG, minor:** creating a source with a U+0000 in `rootSelector` (`"a\u0000b"`) answers `500`: `config` is jsonb. It needs a signed-in user,
   and nothing is stored. Refusing it in `WebhookSourceConfigPayload.toDomain` fixes it. I did not check whether REST sources do the same.
2. **MINOR:** if the flag is turned off for an owner who has a token, the source page still says "Active token" while deliveries get
   `401`. Say so there before the flag is ever used as an off switch.
3. **MINOR:** the selector WARN says "yielding zero rows", but a webhook delivery is refused with `422` and the rows are kept.
4. A sender that writes a large body without reading may see a broken connection, not the `413` or `401`, because the server refuses
   before reading. Python's `urllib` did with 3 MiB; `curl` read the answer. This follows from the design; the docs could mention it.
5. `V170WebhookIngestNonSuperuserSpec` could seed rows before V170, so the case I ran by hand stays covered.
