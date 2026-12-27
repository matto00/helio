## Evaluation Report — EVAL_CYCLES=2 (evaluation-5.md)

Reviewed commit `33f1d0a3550eaa75b95186ae866c9e513c0f122e` (since the last review: `689a1b901..33f1d0a35`), live base `92dcc42bf55baaf23b767e3e7d27f3cdebdd0295`.

### Phase 1: Spec Review — FAIL

Rule of this round: outbound replies are not quoted in the log. Met for the token request and for single and paged reads; change request 1 covers the connection test.

### Phase 2: Code Review — FAIL

| Question | Result |
| --- | --- |
| Is reply parsing unchanged? | Yes: over 61 reply shapes the pinned connection reads the same status, headers, content type, body or failure as one with the default settings |
| Do the server's own request-parsing settings hold? | Yes: `application.conf` is untouched, and the new settings are applied to outbound connections only |
| Does every outbound Pekko client use the settings? | Yes: the pinned connections (object reads included), both Google token exchanges, the Google profile request, the Claude and the Resend client |
| Is the filter narrow? | Yes: other failures of the same library, and Helio's own lines, still log |
| Does the filter work on the `json` appender? | Yes: probed in a JVM started with `LOG_FORMAT=json`, reading what that appender wrote |

The value without bytes in `RedactionMatcher` is handled, with a case. The three outdated mutation files are gone.

Gates, run by the evaluator:

| Gate | Result |
| --- | --- |
| lint, `format:check`, typecheck, frontend build, schema drift, OpenSpec hygiene, Scala quality | exit 0 |
| `npm test` | root 1,431 passed; frontend 13,920 passed; 0 failed |
| Backend: this change's specs, every REST spec, connection test, connector, sign-in, Google Sheets, BigQuery, outbound client, webhook ingest and logging specs (136 suites) | 1,390 passed, 0 failed |
| `e2e/hel595-oauth-client-credentials.spec.ts` | 1 passed |

The merge of `main` brings only its own files.

### Phase 3: UI Review — PASS

Checked in the running app at 1440 and 390 px, light and dark. The edit form says "The client secret is never shown again." under "Client secret"; a bearer Connector's form keeps its text. On the completion page the two sentences are
8 px apart, as the title and its subtitle are, and the bearer page is unchanged. No overflow and no error of the app.

### Overall: FAIL

### Change Requests

1. **Apply the rule of this round to the connection test's log lines.** Both are in `RestRequestIssuer.scala`: the warning in the `recover` of `runTest`, and `logFailure`. The details and the expected change were given to the orchestrator.
   Extend `OutboundReplyHeaderLogSpec` to the connection test, red first; it covers the token request and a read today.

### Non-blocking Suggestions

- `.auth-card__subtitle:has(+ .auth-card__subtitle)` also matches the forgot-password and reset-password pages, which have two such sentences in a row and were not part of this change. Matching `+ .auth-card__subtitle--wrap` instead
  limits it to the completion page.

### Critical Path

Change request 1 is the only thing between this change and a pass: two log lines in one file and one spec case. It changes no answer to a user. Recommendation: allow one more narrow round for it, then an evaluation
limited to that diff.
