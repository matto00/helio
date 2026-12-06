## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed tree: `bbd25d47ccd0b864480308f9146f367f9982568a` (branch `bug/capability-tokens-out-of-logs/HEL-1861`; only the untracked change dir is new). The spawn-cwd guard returned `READY`.

### What I verified (with evidence)

**Round-1 change requests, checked against the tree rather than the round-1 report**

- **CR1 (spec contradiction): fixed.**
  - `specs/metric-history-delta-ui/spec.md` copies the live requirement in full (`openspec/specs/metric-history-delta-ui/spec.md:153-159`, one scenario). It rewords the requirement and the "Public delta" scenario to use the header.
  - `specs/insight-render-store/spec.md` copies the live "Public insight read" requirement and all four of its scenarios word for word (live `:65-88`). Only the transport clause changes.
  - The `public-dashboards` delta carries over the live requirement (`:64-85`) and all four existing scenarios, and adds three.
  - I grepped every live spec for `token=`. The remaining hits are:
    - `ask-your-data:25` (about refusal; still true)
    - `connector-completion-token` (out of scope)
    - `output-history-api:127` (`&token=`; still true through the query fallback; see notes)
- **CR2 (renderer must never throw): fixed.** D1 now requires a never-throwing renderer: any parse failure masks the whole query as `?<mask>`. Task 1.1 lists `token=%zz`, a bare `&` and a value with no `=` as unit cases.
- **CR3 (planned test rewrites): mostly fixed.** D5a, task 4.4a and C4 now list the jest files that change because the wire contract changes. One file is missing from the list; see note 1.

**Ground-truth claims in the design, re-checked fresh**

- **One URI log sink.**
  - `api/http/TopLevelErrorHandlers.scala:47` logs `${req.uri}` raw.
  - Across `backend/src/main/scala`, the only URI or MDC log sinks are that line and `:113` (the CORS cause description, with no query).
  - `TraceContextDirective` puts only the trace id into MDC.
  - There is no `logRequest` or `DebuggingDirectives`.
- **Handler placement.** In `ApiRoutesTree.scala:87-89` the order is corsRejection, then `cors`, then `handleExceptions(topLevelExceptionHandler)`. `pathPrefix("auth") { concat(auth.routes, oauth.routes, ...) }` (`:125`) is inside it, and `oauth` is constructed unconditionally (`ApiRoutesServiceWiring.scala:303`).
- **CORS.** `corsSettings` (`ApiRoutesServiceWiring.scala:310-312`) overrides only origins and methods, so the custom header is admitted by pekko-http-cors's default. Task 4.2's preflight test guards this.
- **Server sites.** `PublicDashboardRoutes.scala` has exactly 9 `"token".optional` reads, at lines 86, 113, 130, 149, 166, 187, 205, 227 and 246.
- **Frontend senders.** There are 9 senders, one per route:
  - `publicDashboardService.ts`: panels, form-schema, rows, output-meta, filter-capabilities and distinct-values
  - `insightService.ts:118`, `outputHistoryService.ts:108`, `provenanceService.ts:51`

  The only other `?token=` is the share link built in `DashboardShareDialog.tsx:50`, which stays page-URL by design. The public panel body has no `<img src>` reading the token, so no request is left that cannot carry a header.
- **OAuth forced-exception path is plausible on the real tree.**
  - `handleCallback` runs `authService.validateCsrfState(state)` under `onSuccess` (`OAuthRoutes.scala:128-131`). That calls `OAuthStateRepository.validateAndConsume` (a `sqlu DELETE ... WHERE state = $state`).
  - A failed Future therefore reaches `topLevelExceptionHandler`.
  - D4 requires the executor to probe it, and forbids a test-only route.
  - No HEL-499 file needs editing to drive it.
- **Guard harness exists.** `CompletionTokenNoLogSinkSpec` attaches a root appender, forces every logger to `ALL`, sets `pekko.loglevel=DEBUG` and runs over the real `ApiRoutes` through `startInsightApi`. D4's guard can reuse this harness.
  - D4 is non-vacuous because it requires the handler's line to have been captured for each forced exception.
  - D4 is mutation-proven because reverting D1 must turn it red.
- **Docs.** CLAUDE.md names `?token=` only at lines 162 (form-schema) and 178 (public insight). Task 3.1 targets exactly those.
- **HEL-499 avoidance.** No task or decision touches `AuthService.scala`, `AuthRoutes.scala`, `ServiceError.scala`, `ServiceResponse.scala` or the auth error schemas or fixtures. C2 parks and reports if a change there becomes necessary.
- **Scope against the ACs.**
  - AC1 is covered by D1, 1.1 and 1.2.
  - AC2 is covered by D2, D3, D5, 1.3-1.5, 2.1-2.2 and 4.2-4.4. The query fallback is kept for the page URL and existing clients, as the driver brief asks.
  - AC3 is covered by D4, 4.1 and 4.5.
  - The residuals (host logs, Cloud Run, server-level request-line logging) are documented in 4.7, not filed as follow-ups, as the brief requires.
  - No placeholders or TBDs. I found no contradiction between the proposal, design, tasks and specs that would block implementation.

### Verdict: CONFIRM

All three round-1 requests are addressed in the artifacts, and the design's claims hold on the tree. The remaining items below are small enumeration and ordering nits that a competent executor resolves without guessing. None of them is a design flaw.

### Non-blocking notes

1. **One more contract-change test file belongs on the D5a list.** `frontend/src/features/dashboards/services/dashboardService.shared.test.ts:43-46` asserts that `fetchPublicPanelRows(..., "tok", ...)` is called with `params: { token: "tok", offset: 0, limit: 50 }`. It goes red after task 2.1 for the same wire-contract reason as the other D5a files. Read literally, C4 ("only ... D5a list") would forbid editing it. The executor should add it to the D5a/4.4a list and to the PR's contract-change heading, not treat it as an unplanned fix.

   The same file and `publicDashboardService.outputMeta.test.ts` also assert exact configs for the no-token call (`{ params: { offset, limit } }` and `{ params: undefined }`). D3's helper must therefore add no `headers` key at all when the token is `undefined`; an empty or `undefined` `headers` key would break those assertions. They should stay unedited.

   I searched the other public-variant tests (`ProvenanceTrigger.test.tsx`, `CitationChip.test.tsx`, `useOutputHistory*.test.tsx`, `PanelContent.*`, `InsightPanelBody.test.tsx`, `panelThunks.nonOwner.test.ts`). They mock the service functions and assert their arguments, not the wire, so they are unaffected.
2. **Ordering conflict between C1 and task 1.5.** C1 puts tasks 4.1-4.4 before any task in groups 1-3, but 4.2 and 4.3 read the seam fixture that task 1.5 creates. Create the fixture together with the red tests. The red runs should then fail on their assertions (header absent, `token` present in `params`), not on a missing file or import: a compile-only red proves less.
3. **The precedence scenario relies on a private dashboard.** The `public-dashboards` delta says "`X-Share-Token: <invalid>` with `?token=<valid>` gets the private-resource `404`". That holds only on a dashboard with no public viewer grant. The 4.2 route spec should use a private dashboard, as the "Invalid token" scenario already does implicitly.
4. **`output-history-api/spec.md:127`** still spells the public history route as `?limit=&since=&token=`. This stays true under the query fallback, so it is not a contradiction. For consistency with the `insight-render-store` delta, a delta could mention the header too. This is optional.
5. **OAuth probe.** If the forced state-lookup failure turns out to carry the canary in the throwable text, the guard will stay red after D1. That is a real finding: the executor should stop and report it, not narrow the scan.
