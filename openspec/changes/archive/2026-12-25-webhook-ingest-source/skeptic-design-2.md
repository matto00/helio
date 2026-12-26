## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed commit `1d03d8b9fe18424fe3a6397cb50608cdcb6a1d45` plus the uncommitted change directory. `prior-reports.sh`: `READY count=1`.
All four change requests of round 1 are resolved in the artifacts, and I found no new blocking problem.

### What I verified (with evidence)

Checked against the code, not the artifacts' own statements:
- D2/D4 isolation: `AuthDirectives.scala:197` and `RateLimitDirective.scala:66-67` resolve only `helio_pat_` bearer tokens. `health.routes` sits before `pathPrefix("api")` in `ApiRoutesTree.scala:112-113`, inside `cors` and the handlers, so a mount beside it skips cookie, CSRF, confinement and the general limiter as D4 says.
- D5: `FeatureGate.decide` gives `Some(answer)`, or `None` for a failed read; `isOn` turns `None` into `false`. The design uses the right one. `findUserByTokenHash` is the by-hash privileged precedent.
- D6: `ReadReservations.begin` and `PageHold.toParse` take a `maxWait: () => Option[FiniteDuration]`, capped by the pool timeout, so one shared 3 s deadline can be built with no change to the pools. `scanWide`, `estimateParseBytes` and `detectColumns` (same-hash and long-name guards, column count) exist as described.
- D7 lock order: `consumeResetPassword` updates the `users` row before it deletes tokens; `createIfSessionAlive` takes `users FOR SHARE`, which conflicts with that. A post takes source then token and no `users` lock. I found no inversion among post, rotate, revoke, reset and cascade delete. `triggerAutoRunFireAndForget` exists and recovers its own failure.
- D8/D9: `loadRowsWithStats` makes its own rows unit for a standalone load; `loadPreRead` claims before `parsePre`; a refused claim is a busy `SourceReadLimitException`, which `SourceReadRefusal` maps to `503` with a retry-after.
- V170 is free: the highest migration is V169 on `origin/main` and on the HEL-2239 branch.
- `openspec validate webhook-ingest-source --strict`: valid. I diffed the four MODIFIED requirements against `openspec/specs`: only webhook/push text is added, and no scenario is lost.

Probe (spray-json 1.3.6, the project's jar, max depth 64; control: ordinary values parse and print):
- `1e400` and `1e2000000000` parse and print compactly in under 60 ms, and a non-finite `JsNumber` prints `null`. So a huge exponent does not expand and does not break a run or preview.
- `1e99999999999` throws `java.lang.NumberFormatException`, not spray's `ParsingException` (note 1 below).
- `BigDecimal.remainder(1)` on exponents down to -2147483647 takes 0 ms, so schema inference is not a CPU hole here.

### Stated selection criterion

For the row store (D1): "a store HEL-606/609/610 extend with no migration of rows" (Goals), applied through the D1 table over the needs "Write of 10,000 rows", "Nested or changing columns", "Rows and schema change together", "HEL-606 append + total cap", "HEL-609 dedupe", "HEL-610 replay", "Delete, teardown, RLS".
For the token (D2): "A PAT resolves to its user and is then narrowed; a narrowing bug is full account access."

### Prior change requests

- skeptic-design-1.md #1: "**A malformed `Authorization` header writes the live token to the log (breaks C2 and the spec's "no log line" rule).**" "Required: D4 or D5 says `authorization` is added to that list, and a task covers it. Task 4.5 as written cannot see this, because a route test kit never parses raw headers: require a test through a real bound server that sends `Bearer <token>` and `Bearer "token"` and checks the captured log, with the setting removed as the mutation." — RESOLVED
  - Setting: D4 adds `authorization` to `ignore-illegal-header-for`; task 2.7 builds it. `application.conf:24` holds only `x-forwarded-for` today.
  - Test: task 4.5 names the real bound server, both header forms, and removal of the setting as the mutation; the spec has the scenario "A mistyped header does not leak the token".
- skeptic-design-1.md #2: "**A column name containing NUL is a 500 (breaks AC3 and "none of these SHALL be a `500`").**" "Required: state in the spec and D6 what happens to NUL and to an unpaired surrogate, separately for names and for values. [...] Then give task 4.2 the expected status of each." — RESOLVED
  - Rule: D6 and the spec refuse U+0000 and an unpaired surrogate in any name or value with one fixed `422`. This is stricter than I suggested for values, and the reason given (a run's snapshots are jsonb) is sound.
  - Test: task 4.2 states `422` for each character in a top-level name, a nested name and a value.
- skeptic-design-1.md #3: "**D5 step 5 uses the wrong gate call, so a database fault tells a valid sender its token is bad.**" "Required: use `decide`, with `Some(false)` giving `401` and `None` giving `503`. Add both cases to task 4.1. Also put the `503` in the spec: it currently lists `503` only for capacity." — RESOLVED
  - D5 uses `decide` with those outcomes; task 4.1 has both lookup failures and the `isOn` mutation; the spec states the `503` and has the scenario "A database fault is not a bad token"; C3 was updated to match.
- skeptic-design-1.md #4: "**Preview has no memory bound in the design.**" "Required: D9 states that preview goes through the engine's pre-read and claim path (`loadRowsWithStats` / `loadPreRead`) or an equivalent reservation taken before parsing, that a refusal is the existing busy `503`, and how many rows it returns. Add a test that a full pool refuses the preview." — RESOLVED
  - D9 states the path, the `503` and 10 rows; I confirmed above that this path claims before it parses. Task 4.2 and the spec scenario "Reading stored rows is bounded too" cover the full pool.

The round 1 non-blocking notes were also taken up: explicit grants (D3, 4.4), one shared deadline (D6), no wait on auto-run (D7), `+json` types (spec, 4.2), the injected budget (4.2), the kind list text (D9) and `ApiRoutesTree.scala`'s size (D4).

### Criterion drift

Unchanged. Both quotations recorded in round 1 are still in design.md, and the D1 table has the same needs.

### Verdict: CONFIRM

### Non-blocking notes

1. Task 4.2 lists "huge exponent" with no expected result. `1e400` should be stored (`200`). `1e99999999999` makes the parser throw `NumberFormatException`, so a handler that catches only `ParsingException` answers `500`, which the spec forbids. Catch every non-fatal parse failure as the `400`, and test both numbers. Do not log the exception: its message quotes the body (HEL-311, `RestRequestIssuer.decode`).
2. `RestRootSelector.bounded` logs a WARN naming a "REST source" and the selector on each mismatch. For this kind that is misleading and repeats on every delivery. No payload text is in it.
3. Re-word the shared limit messages as well as the selector ones. `TooDensePrefix` says "The response is too dense", and `PerPrincipalBusyMessage` speaks of REST and BigQuery connectors; neither fits an outside sender.
4. The source preview endpoint is `SourceRefreshPreviewOps.preview`, in `SourceService`, which has no engine today, unlike `SourceSampleService`. Decide the wiring early, and keep the rows pool injectable or the full-pool test cannot be written.
5. D1's row-storage choice still has to go to the driver before Execution, as Planner Notes says. This verdict does not replace that confirmation.
