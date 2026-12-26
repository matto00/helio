## Evaluation Report — EVAL_CYCLES=1 (evaluation-2.md)

Reviewed commit: `fc5eec19f215c8db555b78e4a508b4c709335540`, base `92dcc42bf` (still the tip of `origin/main`; V173 is free).

### Change requests of evaluation 1 — all resolved

1. **Timing.** The config decode, one decrypt and one HMAC now run whatever the lookup found. `WebhookSignedWorkSpec` counts the
   work for six targets, and its committed red run shows no HMAC for five of them. My own timing on the running server (a wrongly
   signed body of 2,097,000 bytes, 400 requests per target, interleaved): medians of 2.088 ms for an existing source, 2.072 for an unknown
   id, 2.104 for the other service and 2.076 for a token source. The 1 ms gap is gone; at 100 bytes the four are within
   0.007 ms. Evidence:
   `/home/matt/Development/helio/.concertino/runs/HEL-2271/evidence/.concertino/scratch/HEL-2271/eval2-timing.txt`.
2. **Sender choice on phones.** At 430, 390, 375, 360 and 320 px every option lies inside the control and nothing overflows. The rule
   is scoped to this form, so the other users of the shared control are unchanged. The e2e spec checks 1280, 390, 375 and 360.
3. **Load failure text** names the signing secret on a signed source, and a test asserts it.
4. **Stripe's refusal** now reads for a person and still quotes nothing.
5. **Inline name** replaced by an import.

### Phase 1: Spec Review — PASS

Issues: none. The spec's limit-notice text was changed with the code.

**The D4a extension, as design.** The order is right. Counting the per-source limit first bounds everything behind it, and
releasing before a statement removes the path by which a slow database fills the pool with bodies that already have their answer.
Deciding the `429` note in memory is needed: a conditional UPDATE is still a round trip.

**The table of exits, checked against `deliver()`, `afterVerification()`, `storeCounted()` and `held()`:**

| Exit | What the code does | Row holds |
| --- | --- | --- |
| address budget, `check()` refusals, no pool capacity | no hold exists, no statement | yes |
| body refused | the hold is released in `andThen`; no statement | yes |
| `401`, failed lookup, flag off, flag unreadable | slot and bytes held across the lookup and flag read only | yes |
| `429` | counted once; released; one note a minute | yes |
| set-up check | counted; released; one UPDATE | yes |
| byte cap | counted; the refused claim counts nothing; released; one note | yes |
| busy at the first shared wait | counted; released, then noted | yes |
| busy at the parse wait, `400`, `422` | the unverified hold went at hand-over; the shared hold goes in `held()`'s `transform`, before the note | yes |
| stored, or `401` from the write | shared reservation only | yes |
| a failed future anywhere | `andThen` releases what is left; releases are idempotent | yes |

The per-source limit is counted exactly once on every path. The token path keeps its order (type, limit, length, capacity).

### Phase 2: Code Review — PASS

| Gate, run by me | Result |
| --- | --- |
| lint, format, frontend typecheck, build | pass |
| `npm test` | pass: 1,427 + 13,928 tests |
| `sbt testFull` in 10 shards | 15,850 tests, 0 failed; one suite aborted in shard 3, see below |
| schemas, scala-quality, openspec, spec-structure, tokens, credential-leak, e2e-types, eslint-ts-rules, migration-versions checks | pass |
| Playwright `hel2271` and `hel604` | pass: 7 of 7 |

**The aborted suite is not this change.** `V99PreventZeroRootPipelinesMigrationSpec` could not start its embedded Postgres: the log
says `could not bind IPv4 address "127.0.0.1": Address already in use` on its random port 41955, then a 10 s start timeout. Other
lanes were running sbt at the time. The branch does not touch the suite, and it passed twice when run alone (4 of 4 each).

The new specs can fail: their committed red runs show 5 of 7 and 2 of 2 failing before the fix. `WebhookSignedNoteSpec`
blocks every note and checks the pool, the owner's count and that the body is collectable. Issues: none.

### Phase 3: UI Review — PASS

Same walk as in evaluation 1, both themes, 1440 to 390 px, with deliveries I signed. The Stripe notice now says "Delivery limit
reached." and that Stripe sends it again; the GitHub one keeps "Events were lost." No overflow; focus and Escape work; the
only console errors were the two requests I made fail on purpose.

### Overall: PASS

### Non-blocking Suggestions

1. `design.md` D4a, last sentence: "until one of them moves on (3 s at most)" is true of one wait. An owner with several sources can
   refill their share, so four such owners can keep the pool full for longer. Same order as the 4-network residual already accepted.
2. D4a's table, "Limits already counted": busy, `400` and `422` have also claimed owner bytes by then (and are given them back). Only
   the second column omits it.
3. The in-memory `429` note is keyed by source, not credential. If the secret is replaced (which clears `last_limited_at`) and the
   limit refuses again within the same minute, that refusal is not shown unless refusals continue past the minute.
