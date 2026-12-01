## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed commit: `0894ed6cb2a8f4972880f249b94d43927db41635` (base resolved live: `6fa319d1a156c54f13d9d91ba75dea43d2b28eba`).
I did not rely on anything the executor reported about its own gates. Every result below comes from my own run in
the worktree, against the lane DB `helio_hel1010` with `ANTHROPIC_API_KEY` empty. After my temporary reverts and
mutations, the worktree was restored to a clean tree at HEAD (checked with `git status`).

### Phase 1: Spec Review — PASS
- AC1 (no token in any request URI reaching the backend): PASS. The GET `?token=` handler is gone, and the lookup is
  `POST /api/connectors/completion/lookup` with body `{token}`. The client posts with no `params`. Live probes against
  the running backend: `GET /api/connectors/completion?token=<live>` returns 401 and `GET .../lookup?token=<live>`
  returns 401, so neither is honoured.
- AC2 (indistinguishability re-verified): PASS. `ConnectorCompletionLookupApiSpec` checks that expired, consumed,
  superseded, unknown, never-existed and empty tokens all get the same status and a byte-identical body, with a live
  200 as the positive control. Live curl probes agree: unknown and empty both returned
  `{"message":"This completion link is invalid or has expired"}` with 400, and the live token returned exactly
  `{"authType":"bearer"}`.
- No extra query on failure paths: PASS. The service is untouched (`describePending` → `resolveValidToken`, one hash
  lookup). Malformed bodies are refused by the rejection handler before the service is called.
- Narrow response: PASS. The 200 body has exactly the keys `authType`, `apiKeyName` and `apiKeyPlacement`, and a
  Connector with `defaultHeaders` set does not leak them (spec line 55ff).
- AC3 (mechanical check, proven by mutation): PASS. I re-ran these independently (see Phase 2).
- AC4 (stronger D5 wording restored): PASS. It is restored in the living-spec delta, as the driver instructed (an ADDED
  requirement in `specs/connectors/connector-completion-token/spec.md`); the archive is untouched. No softened
  GET/query wording remains in `openspec/specs/**`.
- Contracts outside the web client: none changed. helio-mcp only builds the page URL
  (`helio-mcp/src/helioApi.ts:504`). Nothing in helio-mcp, `docs/`, CLAUDE.md or the living specs refers to the
  removed GET.
- Schemas and seam: the new `schemas/sources/completion-lookup-request.schema.json` is consistent with
  `completion-request.schema.json`, and the response-schema description is updated. The shared fixture is asserted
  by jest (method, path with no query, body, no axios config) and posted by the backend spec to the real route, which
  answers with the token-refusal body rather than the malformed-body 400. `check:schemas` passes.
- Tasks 1.1–4.6 are all marked done and match the diff. No scope creep. The submit path's new fixed malformed-body
  400 is sanctioned by design D4a. No migration.
- workflow-state `CONSTRAINTS`: `[]`, so there is nothing to honour.

### Phase 2: Code Review — PASS
Gates, my own runs:
- `npm run lint` 0, `npm run format:check` 0, `npm run typecheck` 0, `npm --prefix frontend run build` 0. The built
  `dist/app.html` still carries `<meta name="referrer" content="strict-origin">` straight after the charset.
- `npm test`: root 89 suites / 941 tests and frontend 958 suites / 11205 tests, all passing.
- `sbt testFull` across 6 shards (`HELIO_TEST_SHARD_COUNT=6`, indices 0–5, each rc=0, guard `failed=0 aborted=0`):
  1732 + 1321 + 2087 + 1445 + 1911 + 2315 = 10811 succeeded, 0 failed. The 5 cancelled tests are the opt-in
  `HELIO_MEASURE` ones.
- Pre-commit check scripts also run, all exit 0: repo-integrity, e2e-types, schemas, spec-structure, openspec,
  scala-quality, e2e-evidence-paths, e2e-user-cleanup, no-credential-leak, eslint-ts-rules, tokens,
  test-temp-dir-hygiene.

Red-first genuineness (executor item 1). I re-ran the reds by temporarily running
`git checkout 6fa319d1a -- <4 impl paths>`, then restored HEAD:
- Backend: 5/5 fail in the same way as `red-1-backend.txt`. Lookup gets 401 on the missing route. The signed-in
  truncated submit echoes the token in the 400 body, which confirms D4a fixes a real, pre-existing exposure. The
  removed GET returns 200 with the auth shape.
- jest: fails with the same `TypeError ... reading 'data'` as `red-2-jest.txt`.
- e2e against the base backend and base client fails at line 50, the URL assertion:
  `GET /api/connectors/completion URL ... ?token=<tok>`, matching `red-3-e2e.txt`.

The reds are genuine. The hook running full jest is a legitimate reason they could not be committed (C12's fallback).

M4 (item 2). On its own, M4 cannot reach the URL assertion: the backend no longer honours the GET, so the 401 sends
the page to `/login` and the test goes red on "field renders". The URL assertion is still shown to be failable,
because the base run above (client GET with the token in the query, backend honouring it) goes red exactly on the URL
assertion. Combined with the field-render positive control, the e2e fails if a token-bearing URL is ever sent and
honoured, and it also fails if it is sent but not honoured. Accepted.

M3 without the override (item 3). I re-ran M3, M3-without-override and M3c myself, using temporary subclasses of
`CompletionTokenNoLogSinkSpec` that were removed afterwards:
- M3: a body-rendering `logRequest` at Debug goes red on the log assertion
  (`eval-access .../lookup {"token":"<tok>"}`).
- M3 at `pekko.loglevel=INFO`: fails closed on the drain sentinel rather than passing vacuously.
- M3c: plain `logRequestResult` stays green.

Failing closed is stronger than the design's predicted green: the guard refuses to certify a capture it cannot see.

M1, re-run by me: adding `system.log.debug(s"... ${request.token}")` in the lookup goes red on the log assertion.
M5, re-run by me: removing only the meta tag sends the full page URL as `Referer` on the POST lookup, and the e2e goes
red. M2 and M6 are corroborated by the base-code reds (the GET is honoured, and the truncated body is echoed).

StrictMode double lookup (item 4). This is dev-only, and the lookup is read-only and mutates nothing (the spec asserts
`stillPending`). Every observed lookup is still checked for token in URL and `Referer`, and the method set must be
exactly `POST`. Acceptable.

Shared mtime (item 5). Nothing in this verdict rests on mtime ordering or on the executor's transcripts. Every claim
above comes from my own re-runs. No gate defect.

Code quality:
- The rejection handler is scoped to the two completion paths and uses a fixed message.
- Non-entity rejections (the `MethodRejection` of a GET) pass through to `authenticate`; I confirmed 401 live.
- The live probes also confirmed the fixed message for truncated JSON, non-JSON, `text/plain` and a truncated
  submit: `{"message":"The request body is malformed."}`.
- The spec's `eventText` covers formatted and raw message, arguments, MDC, key-value pairs, logger and thread names,
  and the throwable chain. Levels are restored and the appender is detached in `afterAll`.
- No dead code, no `any`, no inline FQNs, and the files are within budget.

### Phase 3: UI Review — PASS
- The UI was checked in the running app on port 6442 through fresh, cookie-less Playwright contexts, using a script
  in lane scratch.
- Matrix: light and dark themes × valid / invalid / missing token × 1440 / 1100 / 768 / 390 px, 24 screenshots in
  all. They are persisted durably (outside the worktree) at
  `/home/matt/Development/helio/.concertino/runs/HEL-1010/evidence/eval-1-visual/`.
  sha256 prefixes: `valid-light-1440.png` 203748c81a831e79, `valid-dark-390.png` 961fbd3883f30670,
  `invalid-dark-768.png` bd263bf224d5f589.
- Valid token: the "BEARER TOKEN VALUE" field and the "Submit credential" button render. Invalid token: "This
  completion link is invalid or has expired. Ask for a new one." Missing token: "This link is missing its completion
  token."
- `data-theme` matched the requested theme in every case, `meta[name=referrer]` read `strict-origin`, and there was
  no horizontal overflow at any width. Visually the page is unchanged; the meta tag has no layout effect.
- Across all 24 loads, no backend-bound request had the token in its URL, and every `Referer` was exactly
  `http://localhost:6442/`.
- No JS exceptions (no `pageerror`). The only console errors were network-level: the pre-existing anonymous
  `/api/auth/me` 401, and the expected 400 refusals on invalid tokens.
- The e2e `hel1010-completion-token-transport.spec.ts` passed 3/3 on HEAD. The throwaway user was deleted by the
  spec's teardown, and my own probe user was deleted by exact id via `buildUserDeleteSql` (0 rows remain).

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- design.md D4/D5 still predict "M3 without override = expected green" and "M4 red on URL". Before archive, consider
  amending them to the observed outcomes: M3 without the override fails closed on the drain sentinel, M4 goes red on
  the field-render control, and the URL assertion's failability is proven by the base-code red (`red-3`). That way
  the planning artifacts match the evidence.
- The evidence transcripts are post-processed by an over-broad redaction (for example, `<token>nTokenNoLogSinkSpec` in
  M1 and M3 mangles the class/thread name), so they are not raw output. Future lanes should redact by the exact token
  value only.
- Out of scope, follow-up candidate: if a human opens a completion link in a browser carrying a stale or foreign
  `helio_session` cookie, the lookup gets 401 from `optionalAuthenticate` (invalid credential means 401 by design) and
  the client redirects to `/login`. I observed this in the shared MCP browser. It predates this change (the old GET
  went through the same directive), but it makes the out-of-band handoff fail for that user.
