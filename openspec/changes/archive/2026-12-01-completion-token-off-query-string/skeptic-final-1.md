## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `0894ed6cb2a8f4972880f249b94d43927db41635`. The base was resolved live with `resolve-review-base.sh` to `6fa319d1a156c54f13d9d91ba75dea43d2b28eba`. I also reviewed the uncommitted orchestrator edit to `design.md`.

Every result below comes from my own runs. Each mutation was reverted afterwards. `git status` is the same as when I started: ` M design.md`, `?? evaluation-1.md`, plus this report. I started the servers with `start-servers.sh` (lane DB `helio_hel1010`, `ANTHROPIC_API_KEY` empty) and stopped them with `stop-servers.sh` (`STOPPED ports=6442,9349`).

### What I verified (with evidence)

**AC1: no token in any request URI reaching the backend. MET.**
- Code. `ConnectorCompletionRoutes.scala`: the `GET parameter("token")` branch is gone. The lookup is now `POST connectors/completion/lookup` with `entity(as[CompletionLookupRequest])`. No completion route reads a query string. On the client, `connectorCompletionService.ts` calls `httpClient.post("/api/connectors/completion/lookup", { token })` with no `params`.
- Referer. `frontend/app.html` adds `<meta name="referrer" content="strict-origin">` directly after the charset meta. In the running app, `document.querySelector('meta[name=referrer]').content` returned `strict-origin`.
- e2e `hel1010-completion-token-transport.spec.ts` on HEAD, `--repeat-each=2`: 2 passed. Throwaway users were deleted by the teardown.

**AC2: indistinguishability re-verified. MET.**
- I ran `ConnectorCompletionLookupApiSpec`, `CompletionTokenNoLogSinkSpec`, `PublicRouteOwnerIdLeakApiSpec` and `ConnectorCompletionServiceSpec` together, with `-batch -Dsbt.server.autostart=false`. Both project-path lines name this worktree. Result: `Suites: completed 4`, `Tests: succeeded 28, failed 0`, guard `failed=0 aborted=0`.
- The lookup spec checks that expired, consumed, superseded, unknown, never-existed and empty tokens get one byte-identical status and body. A live 200 is the positive control.
- The 200 body's key set is exactly `{authType, apiKeyName, apiKeyPlacement}`, and a `defaultHeaders` secret does not leak.
- `ConnectorCompletionService` is untouched (empty diff), so the single-lookup refusal path is unchanged. Malformed bodies are refused before the service is called, so no failure path gains a query.

**AC3: the mechanical check fails when a token can reach a log sink or a request URI. MET.** I applied each of these mutations myself and judged them by the failing assertion:

| Mutation (mine) | Result |
|---|---|
| A: `trace`-level log of the raw token on the unknown-token path, through a logger created lazily after `beforeAll` (`skeptic.mutation.lazy`), in the service rather than the route | RED on the log assertion (`a log event contains the sensitive value unknown-…`). So the guard covers TRACE, the service layer, and loggers created after the levels are forced. |
| B: re-add `get { parameter("token") … }` on the lookup path, next to the POST | RED: `[GET lookup path] status 200 body {"authType":"bearer"}` |
| C: remove the scoped handler from the submit path only (literal removal) | RED on the response assertion: a signed-in truncated submit body echoes `trunc-…` in `"The request content was malformed: …"`. So D4a fixes a real leak, and both paths are guarded independently. |
| D: the service throws `IllegalStateException("no row for " + rawToken)` | RED on the log assertion: `TopLevelErrorHandlers`' `Unhandled exception … ` event carries the token in the throwable chain |
| M3: a body-rendering access log at Debug around the real tree (`extractLog`, Pekko bus) | RED (`skeptic-access /api/connectors/completion/lookup {"token":…}`) |
| M3c: a plain access log (method, URI, content length) at Debug | GREEN. 31 access-log lines were captured, which is a positive control that bus-routed Debug reaches logback. |
| Override dropped (`pekko.loglevel = INFO`) | Fails closed: `the DEBUG sentinel never reached the logback appender` (line 108) |
| M5: remove the app.html referrer meta (live dev server) | e2e RED: `POST /api/connectors/completion/lookup Referer` |
| M4b: client sends the token in the lookup URL query AND in the body (the backend still honours the body, so the page loads) | e2e RED: `POST /api/connectors/completion/lookup URL`. This proves the URL assertion directly on current code, not only on the base. |

**Scoped rejection handler: correct.** It handles only `MalformedRequestContentRejection`, `UnsupportedRequestContentTypeRejection` and `RequestEntityExpectedRejection`, with a fixed message. A GET still falls through to `authenticate` and gets 401: the spec probes this for both paths, and so does the owner-leak spec. The CSRF and rate-limit checks sit outside the handler. The malformed-body 400 depends only on the request's shape, never on token state, so it is not an existence oracle.

**AC4 / living-spec wording: MET, with no material over-claim.**
- The ADDED requirement in `specs/connectors/connector-completion-token/spec.md` restores "body, not query string / access logs and Referer". It also explicitly excludes the human-facing page URI.
- The living spec has no softened GET/query wording to supersede, and the archive is unedited.
- One small over-breadth, noted below: "send no page path or query in Referer on any request".

**design.md uncommitted edit: honest.**
- Correction 1 (without the override the guard fails closed, not green) matches my own run.
- Correction 2 (literal M4 fails on field render; the URL line's failability is shown by the base code) agrees with the evaluator's observation. My M4b goes further and proves the URL assertion red on current code.

**Nothing outside the web client changed.**
- The diff touches the backend route and protocol, schemas, the shared fixture, the frontend, e2e, and the change dir. It touches nothing in `helio-mcp/`, `docs/` or CLAUDE.md.
- A repo-wide grep finds no remaining consumer of the removed GET. helio-mcp only builds the `/connectors/complete?token=` page URL.

**UI.** The only frontend changes are the meta tag and the service call. The jest seam test passes (`connectorCompletion`, 2 suites, 7 tests). I took screenshots in fresh, cookie-less contexts at 1280x800: valid and invalid tokens, light and dark. In every case `data-theme` matched and there were 0 page errors. The card, field, button and error banner render as on sibling auth-shell pages, with no regression visible. The screenshots are in `/home/matt/Development/helio/.concertino/scratch/HEL-1010/skf-visual/`. They are not load-bearing for this verdict: the UI has no visual change.

### Verdict: CONFIRM

### Non-blocking notes
- `ConnectorCompletionService.scala:~115`: the docstring of `describePending` still says "`GET`-shaped lookup". It is stale now; a one-word fix when the file is next touched.
- Living-spec wording: "The web application SHALL send no page path or query in `Referer` on any request" is enforced only by the `app.html` shell. `index.html` (the landing page) carries no policy. Also, in dev, Vite injects its module scripts before the meta, so those few fetches carry the full URL to the Vite host, not the backend. That is harmless for this requirement, but "requests from the app shell" would be the precise wording.
- Follow-up candidate, already noted by the evaluator and reproduced by me in the shared MCP browser: a browser carrying a stale `helio_session` cookie gets 401 on the lookup and is redirected to `/login`, which breaks the out-of-band handoff for that human. This predates the change.
- Gate defect check: nothing here rests on mtime ordering. No gate defect.
