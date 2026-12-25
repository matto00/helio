## Evaluation Report — EVAL_CYCLES=1 (evaluation-3.md)

Reviewed `32a8b6a5aab165bbfb8a18a1a032fd48c08ec336` against live base `6f3ac786c23fb7e140d53b4ec284b85da5b6619a`, which is still the
tip of `origin/main`. Scope: what changed since the PASS of evaluation-2 on `62be86226`.

### Phase 1: Spec Review — PASS
Issues: none. V170 is still free on `origin/main`. Constraints C1 to C7 are honoured.

**A delivery after a password reset gets `401`** is proven by `PasswordResetWebhookSpec`, test "A reset should revoke the ingest
token of every webhook source of the account, keep the rows, and leave other accounts' tokens". Both tokens deliver `200` before
the reset and `401` after it, the rows stay, and another account's token still gets `200`. It passed in my run.

### Phase 2: Code Review — PASS

**Fix commit `3008448d1`.** `lockSource` now answers whether the source exists. Only the token create uses the answer; the other
callers ignore it as before. A source deleted after the ownership check gives `404 "Data source not found"`, and nothing is written
or audited. A session that has ended is still `401`. The test holds the account row to force the race, and its committed red run shows the `500`.

**Conflict resolutions** (read with `--remerge-diff`): four files.
- `helio-api-contract/SKILL.md` and `services/pipelines/README.md`: both sides kept, nothing lost.
- `SourceRoutes.scala`: the webhook create now goes through `answerCreate`, like the other kinds. It takes no schema claim.
- `WebhookSchemaSeamSpec.scala`: extended, not a conflict. It checks the create reply against the shared schema.

**Where the merged work meets this change:**
- *Create reply:* `{source}` with an empty `source.inferredSchema` and no top-level `inferredSchema`. That is a valid form of the HEL-2240
  envelope, so `createWebhookSource` needs no column copying.
- *`EngineSourceLoadOps`, `SourceRefreshPreviewOps`, `SourceDetailPanel.tsx`:* the two sides change different arms. HEL-583's object
  counts and read notice are intact, and so are the webhook arms.
- *`StoredSchemaReadSiteSpec`:* one added entry for `DataSourceWebhookOps`, which only writes the column list. That is accurate.

Gates run by me on this commit:

| Gate | Result |
| --- | --- |
| `lint`, `format:check`, `typecheck`, `check:schemas`, `check:openspec`, `check:scala-quality`, frontend build | exit 0 |
| `npm test` (2 workers) | 1,427 + 13,851 passed |
| `*Webhook*`, `api.routes.sources`, `services.sources`, `services.ratelimit` | 1,348 passed |
| `services.auth`, `api.routes.auth`, `api.routes.googlesheets`, `domain.features`, `infrastructure.persistence` | 1,689 passed |
| `*Debounce*`, `*AutoRun*`, `*PipelineScheduler*`, `*Schema*`, `api.routes.S*` | 746 passed |
| `e2e/hel604-webhook-source.spec.ts` | 4 passed |

These patterns overlap, so do not add them up. For the rest I read the executor's raw logs and did not rerun it: the nine `i-*.txt`
shards add up to 15,470 passed with no failed or aborted test, and `e2e-final.txt` shows 62 passed.

No touched source file is over 400 lines (largest 397).

### Phase 3: UI Review — PASS
- **One-chunk probe on the real server:** unchanged since evaluation-2 (1.5 MiB `200`, 3 MiB `413`).
- **Header, all ten kinds, ten widths from 1440 to 320 px, with this change's rules and with them removed:** no name is cut at 768 px
  or below. Above 768 px the geometry is identical, so desktop is unchanged. Nothing passes the panel edge at 390 or 320 px.
- **HEL-583's location chip works together with this rule.** The older bug I reported, a Cloud Storage or S3 name with no width on
  desktop, is gone on this branch.
- Servers are stopped and test users deleted.

**The polled width assertion.** I ran the exact assertion on the real source page at 390 px with overflow injected:

| Injected | Document width read | Assertion |
| --- | --- | --- |
| Page body 560 px wide, lasting | 560 | **fails** (correct) |
| Page body 560 px wide for 300 ms | 560, then 390 | passes (intended) |
| Source panel 700 px wide, lasting | **390** | passes |
| Header 700 px wide, lasting | **390** | passes |

So polling did not weaken it: a lasting overflow of the document still fails, and `soft` still fails the test. But the app shell
clips the panel, so the document width does not see an overflowing header or panel. That was equally true before polling. The
name-cut check in the same test does work and has a red run. The product itself is correct: I measured the header directly.

### Overall: PASS

### Non-blocking Suggestions
- **Make the header test able to see a header overflow** (`e2e/hel604-webhook-source.spec.ts`, header test). Beside the document
  width, assert that no element in `.source-detail-panel__header` has a right edge past the panel's. Worth doing if the branch
  gets another commit; not worth a round by itself.
- At 769 px the sidebar appears and the name is still partly cut: 62 of 190 px for a webhook source, 105 for REST. This is as on
  main, and gone by 1100 px.
