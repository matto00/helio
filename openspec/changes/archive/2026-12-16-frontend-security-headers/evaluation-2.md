## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed commit: `cd651dead7487c2e2b5fca37da43ec90fa39e04a` (diff `ebfa585cc..cd651dead`; origin/main has nothing newer).

### Phase 1: Spec Review — PASS
All three change requests are resolved. Task 4.4 stays open on purpose (HEL-837 is not on main).

### Phase 2: Code Review — PASS

**CR1, unread bodies.** My own probes against the real backend, once with LOG_FORMAT=json and once with plain:

| | Cycle 1 (json) | json | plain |
|---|---|---|---|
| 4,000 oversized requests whose body never arrives, token in the query | 4,000 lines, all with the token | 0 lines | 0 lines |
| 600 stalled bodies | 600 lines | 0 lines | 0 lines |
| 8,000 valid reports | 60 + 1 budget line | 60 + 1 | 60 + 1 |

- All of these still answer 204. `/health` with an unread body is now silent as well.
- The filter drops nothing else that I could provoke: `Illegal header`, `Illegal request`, 414, 431, CORS, budget and startup WARNs are all still written in both formats. It needs both a Pekko logger and the exact message start.
- Of the 39 request shapes, the only lines holding a token are Pekko's `Illegal header` / `Illegal request-target` lines for hand-made illegal values. Those exist on main for every route (follow-up candidate, see evaluation-1).
- The specs can fail: I removed the filter from the plain appender only, and all 4 bound-server cases and the logback wiring case failed. The file was restored.

**CR2, privacy.html.** The text now matches what is logged: rule, origin, kind of page, extension flag. It no longer says the browser blocks anything. The 30 days line is unchanged.

**CR3, sanitizer proof.** The host is token-free, the exact `blocked` value is asserted, and both token comparisons ignore case.

**New check mutations.** The 8 mutations (default-src, object-src, base-uri, frame-src, each loosened and removed) fail with that directive's own message only.

Gates run by me:
- lint, format:check, typecheck, build, schemas, openspec, scala-quality, credential-leak, landing-build and hosting-headers checks with selftests: pass.
- Backend suites for logging, security and `ApiRoutes*`: 54 suites, 548 pass, 0 fail, 1 cancelled (gated).
- Frontend jest for hosting, landing, pwaConfig, auth and appearance: 44 suites, 434 pass.
- `npm run e2e:prod-build`: 14 of 14.
- Full `testFull` and full jest were not repeated. They passed at `ebfa585cc`, and the diff since is a log filter, specs, wording, one import move and the check script.

### Phase 3: UI Review — PASS
The production-build walk, header, delivery and service-worker specs pass again. The only UI changes are one sentence in `privacy.html` and an import order.

### Overall: PASS

### Non-blocking Suggestions
- `CspReportBoundServerSpec` asserts only that text is absent. A positive control (one valid report whose `csp_violation` line does appear in the captured console) would stop it passing if the console capture ever broke.
