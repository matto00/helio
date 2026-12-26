## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed commit `1d03d8b9fe18424fe3a6397cb50608cdcb6a1d45` plus the uncommitted change directory. `prior-reports.sh`: `READY count=0`.
The architecture (separate credential, hash-keyed admission, one-row-per-delivery store, single locked transaction) is sound.
Four gaps need a decision in the artifacts first. Two of them break the plan's own binding constraints and were reproduced.

### What I verified (with evidence)

Claims in design.md that hold against the code:
- D2/D4: `AuthDirectives` only resolves bearer tokens starting `helio_pat_` (AuthDirectives.scala:43, :197), so a `helio_whk_` token is anonymous elsewhere. A mount next to `health.routes` (ApiRoutesTree.scala) is inside `cors`, handlers and trace context, and before CSRF, the general limiter and confinement. `ClientIpRateLimiter.limit(policy)` and `observe` exist and are usable there.
- D5: `ApiTokenRepository.findUserByTokenHash` is a privileged by-hash lookup, the precedent cited. The path id is only compared, never queried.
- D7: `lockSource` is `SELECT ... FOR UPDATE`; `createIfSessionAlive` does users FOR SHARE, then session; the reset holds users and works in one privileged transaction (`consumeResetPassword`). I found no lock-order inversion between post, rotate, revoke, reset and source delete. A source deleted mid-post is caught by the token re-check, because the token row cascades.
- D8: `EnginePreReadOps`, `RowsUnit`, `KnownLocalKinds`, `flattenedRows` and `PipelineCostInputGathering` are as described.
- D6: `scanWide`, `estimateParseBytes`, `PageHold`, `detectColumns` (same-hash guard) exist. `toStrict(timeout, maxBytes)` with an explicit maximum is the right form (hazard comment in DataSourceRoutes.scala). Pekko's 20 s request timeout starts at the END of the request (pekko-http-core 1.1.0 reference.conf:39), so the 10 s body read does not count against it.
- D3: V169's constraint list and the `dataset_rows_owner` policy shape match. V170 is free in this tree (latest is V169).
- `openspec validate webhook-ingest-source --strict`: valid. Every modified capability exists in `openspec/specs`.

Probes run (R3: each has a control):
- `'[{"name":"a\u0000",...}]'::jsonb` fails with `unsupported Unicode escape sequence`; the same with `\u0062` succeeds. (PostgreSQL 18.7, local, read-only.) `data_sources.inferred_schema` is JSONB (V94:376).
- A small Pekko HTTP 1.1.0 server with default parsing, sent `Authorization: Bearer <helio_whk_BAD>`, logs `[WARN] Illegal header: Illegal 'authorization' header: ... Bearer <helio_whk_BAD>`. A well-formed header logs nothing. With `authorization` in `ignore-illegal-header-for`, nothing is logged and the header still reaches the route.

### Stated selection criterion

For the row store (D1): "a store HEL-606/609/610 extend with no migration of rows" (Goals), applied through the D1 table over the needs "Write of 10,000 rows", "Nested or changing columns", "Rows and schema change together", "HEL-606 append + total cap", "HEL-609 dedupe", "HEL-610 replay", "Delete, teardown, RLS".
For the token (D2): "A PAT resolves to its user and is then narrowed; a narrowing bug is full account access."

### Verdict: REFUTE

### Change Requests

1. **A malformed `Authorization` header writes the live token to the log (breaks C2 and the spec's "no log line" rule).**
   Pekko logs a header it cannot parse together with its value, at WARN, before any route runs. Reproduced above. The likely cause is an ordinary user mistake: keeping the angle brackets of a documented placeholder, adding quotes, or a trailing comma. The token in that log line is valid.
   `application.conf` already carries the fix for `x-forwarded-for` (`ignore-illegal-header-for`, HEL-837), but only for that header.
   Required: D4 or D5 says `authorization` is added to that list, and a task covers it. Task 4.5 as written cannot see this, because a route test kit never parses raw headers: require a test through a real bound server that sends `Bearer <token>` and `Bearer "token"` and checks the captured log, with the setting removed as the mutation.

2. **A column name containing NUL is a 500 (breaks AC3 and "none of these SHALL be a `500`").**
   D1 chooses `text` for the rows because "jsonb refuses `\u0000`", but D7 writes the column names from the same payload into `inferred_schema`, which IS jsonb. `[{"a\u0000":1}]` is valid JSON, passes every D6 guard, and fails in the write. No artifact mentions it.
   Task 4.2 lists "NUL and lone surrogate" with no expected result, and the spec has none either. Lone surrogates need a rule too: UTF-8 encoding turns one into `?`, so two different names can collapse into one after storage and the stored schema can stop matching the rows.
   Required: state in the spec and D6 what happens to NUL and to an unpaired surrogate, separately for names and for values. Suggested: refuse either in a name, at any nesting level that becomes a column, with a fixed `422`; keep NUL in values; pick one rule for surrogates in values. Then give task 4.2 the expected status of each.

3. **D5 step 5 uses the wrong gate call, so a database fault tells a valid sender its token is bad.**
   D5 says "A lookup FAILURE is the existing `503`", but calls `FeatureGate.isOn`, which fails closed: `decide` maps a failed tier read to `None` and `isOn` turns that into `false` (FeatureGate.scala). A transient failure would therefore answer a correct token with `401`. Many webhook senders treat `401` as permanent and disable the hook.
   Required: use `decide`, with `Some(false)` giving `401` and `None` giving `503`. Add both cases to task 4.1. Also put the `503` in the spec: it currently lists `503` only for capacity.

4. **Preview has no memory bound in the design.**
   D9 gives `SourceWebhookOps` a preview and says nothing about how it reads. The stored text is up to 2 MiB. At the code's own rates (`estimateParseBytes`: 82 B per value, 82 B per key, 240 B per distinct key) its parsed tree is estimated at up to about 100 MB, and `detectColumns` needs all the rows. D6 prices this for ingest and D8 for runs, but a preview written straight from D9 would parse with no reservation, and a signed-in user can send previews in parallel. The heap is modelled at 1,536 MB.
   Required: D9 states that preview goes through the engine's pre-read and claim path (`loadRowsWithStats` / `loadPreRead`) or an equivalent reservation taken before parsing, that a refusal is the existing busy `503`, and how many rows it returns. Add a test that a full pool refuses the preview.

### Non-blocking notes

- V170 grants: V38's default privileges probably cover the new tables, but recent migrations that the privileged pool depends on grant explicitly (V102, V103, V105, V113, V161). The hash lookup, the engine read and the reset's delete all run as `helio_privileged`, so add explicit `GRANT`s and exercise that role in task 4.4, not only the non-bypass one.
- D6 says "waits of at most 3 s". `ReadReservations.begin` bounds the slot wait and the body wait separately, and the parse wait is a third, so the total can be 9 s unless one deadline is shared. Say which is meant.
- D7 awaits the auto-run scheduling after the commit and drops its result. The sender gains nothing from the wait, and a slow evaluation could hit the 20 s timeout and report a failure for a committed post. That is harmless for replace, but would duplicate rows under HEL-606's append. Prefer not to hold the answer on it.
- "A content type other than JSON" should say whether `application/*+json` (for example `application/cloudevents+json`) is accepted.
- At a 2 MiB body the parse estimate cannot reach the 384 MB per-read budget, so the "too dense" `422` can only be tested with an injected budget. Say so in task 2.5 to avoid a vacuous test.
- `EngineSourceLoadOps` ends with a fixed list of supported kinds in its error text; `git grep S3Source` will not find it.
- `ApiRoutesTree.scala` is at 388 lines, and is not among the near-limit files D10 names.
