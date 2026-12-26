## Evaluation Report — EVAL_CYCLES=1 (evaluation-3.md)

Reviewed commit: `55ea9ad52bc9bae0f3775c5d94e364e2524ddabc`. Scope: the difference since `fc5eec19f` (evaluation-2.md) and what it can
affect. `origin/main` is still `92dcc42bf`; V173 is free.

### The final review's change request — resolved

Setting a signing secret no longer answers `500` for a body it cannot read.

- `WebhookTokenRoutes.secretBody` turns a failed read into `None` (too long, cut off, badly framed) or a fixed `408` (stalled). The service
  then answers a fixed `400`: Stripe's own refusal text for a Stripe source, a plain one for GitHub, for which no secret is made.
- On the running server a 5,000-character value got `400` for a Stripe and a GitHub source, the "takes an ingest token" `400` for a token
  source and `404` for an unknown id, all with `no-store` and none repeating the value. So ownership is still decided before the body is judged.
- Pasting it into the page, at 1280 dark and 390 light, shows Stripe's text and no overflow.
- `WebhookSigningSecretBodySpec` uses a real bound server for 11 cases and checks status, text, `no-store`, no ERROR line, nothing
  quoted and nothing stored. Its committed red run has 10 of 11 failing.

### Phase 1: Spec Review — PASS

Issues: none that block (suggestion 1). The D4a table and residual now say what evaluation 2 asked for, and the spec's limit-notice sentence
changed with the code.

The three notes, checked:

- The in-memory `429` note is keyed by credential, so a replaced secret starts clean. The per-source limit itself is still keyed by source, so
  replacing a secret does not reset it. Red run: 1 of 14 failing.
- The limit notice shows for 7 days. I set the time back on a real row: shown at 6 days, not at 8.
- The add-source text says that a Stripe owner pastes the secret Stripe shows.

### Phase 2: Code Review — PASS

| Gate, run by me on this commit | Result |
| --- | --- |
| lint, format, frontend typecheck, build | pass |
| `npm test` | pass: 1,427 + 13,931 tests |
| schemas, scala-quality, openspec, spec-structure, credential-leak, tokens, eslint-ts-rules, migration-versions checks | pass |
| backend, the specs this change can reach | pass: 95 suites, 1,037 tests, 0 failed, 0 aborted |
| backend, shard 3 of 10, whole | pass: 149 suites, 1,397 tests, 0 failed, 0 aborted |
| `V99PreventZeroRootPipelinesMigrationSpec` and the V173 spec | pass: 6 tests |
| Playwright `hel2271` and `hel604` | pass: 7 of 7 |

**What I ran and left out of the backend.** The changed backend code is one route class and two webhook services. I named the specs that can
reach them instead of running whole shards: every webhook, signing, password-reset, `ApiRoutes*`, `ApiToken*`, `api.http`, rate-limit, RLS-guard and
existence-leak spec. The other shards were not re-run; all passed at `fc5eec19f`.

Adding a spec file moved suites between shards, so today's shard 3 is not the one that aborted: 64 of its 149 suites differ and the V99
suite is no longer in it. That is why V99 was run by name.

Issues: none.

### Phase 3: UI Review — PASS

Checked the parts that changed, as above. The only console errors were the two `400` responses I provoked.

### Overall: PASS

### Non-blocking Suggestions

1. `.claude/skills/helio-api-contract/SKILL.md` still says of `signing-secret` that "a bad body is one fixed `400`". Add that a body which stalls
   for 3 seconds is a fixed `408`. It is one line and can go in with the next commit.
