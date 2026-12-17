## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `ed88d33742237844443bae8e7cca2f0b9286a80d` (commits 040ce4290 red, 7304a0364 impl, ed88d3374 toast duration)
against the live-resolved base `bc6eafd4b13225a70dfd20440a708b441165914f` (origin/main).

### Phase 1: Spec Review — FAIL

- AC1 (no raw HTML/non-JSON body in toast or inline): PASS. `issueTest` no longer uses `errorText`; the message comes from
  `ConnectionTestFailure.forStatus`/`forException`, and `ConnectionTest.restUserFacing` guards both REST branches of
  `SourceInferTestOps.testRest`. Verified on the live wire (lane backend, port 9364): `http://google.com/` gives
  `The server answered HTTP 301 (Moved Permanently). It redirects to http://www.google.com: check the base URL.`
- AC2 (what failed and why): PASS. Live: 301, 404 (`example.com/<missing>`), 500 (`httpbin.org/status/500`) and TLS
  (`https://neverssl.com:80/`) each give the designed sentence; refused, hung (deadline) and DNS are covered by
  `DataSourceRoutesConnectionTestErrorsSpec` against real local fixtures.
- AC3 (detail available for debugging): PASS. The live backend log has one warn line per failure with host, connector,
  status or exception class, content type and a markup-free excerpt (for example
  `host=google.com connector=- status=301 contentType="text/html" excerpt="301 Moved 301 Moved The document has moved here ."`).
- AC4 (inline and folded paths use the same normalized message): PASS. Both paths take the text from
  `connectionTestErrorText`. The toast puts `Connection to "<name>" failed: ` in front of the same text. The design (D6) and
  the PR notes (skeptic note 4) accept that prefix. Measured live, in both themes: the inline text on `/connectors` at 1280 px,
  the inline text in the Add Source modal at 1280 and 390 px, and the text after the toast's prefix on `/connectors` at
  390 px are the same string.
- Tasks: 1.1-5.6 done and match the code. 5.7 was parked by the executor; this evaluator did it (Phase 3), so it can now
  be ticked.
- Scope: no scope creep. The SQL fallback text changes from `Connection test failed.` to `The connection test failed.`.
  That is in the PR notes and comes from the shared helper (D6).
- Contracts: no change to the wire shape. `.claude/skills/helio-api-contract/SKILL.md` gained the sentence. The spec
  deltas (`connection-test-endpoint` ADDED, `fetch-error-envelope` MODIFIED) match the code.
- Claims checked:
  - Pekko 599: confirmed registered. `pekko-http-core_2.13-1.1.0-sources.jar`, `StatusCode.scala:201`:
    `val NetworkConnectTimeout = reg(e(599)("Network connect timeout error", ""))`. 477 is not registered. Using 477 is
    correct.
  - `check-constraints-carryover.sh`: `OK`, exit 0. The `## Standing Constraints` section was empty in the red commit and
    `CONSTRAINTS: []`, so the three id sets are all empty.
- **Issue (binding brief, red evidence):** `red-3-frontend-unchanged-code.txt` is not the raw runner output. Its own
  footer says it "abbreviates the DOM dump and stack frames" and replaces the DOM dump with hand-written
  `(rendered inline-error text: ...)` lines. The driver brief says, twice, to commit the raw output of the red run
  (owner triage 2026-12-14) and never to retype runner output by hand. The red result itself is genuine. I checked it:
  a `git worktree add --detach` of 040ce4290 (implementation absent, fresh `npm ci`) running the same suites plus
  `AddSourceModal.restApi` fails 4 tests in 3 suites. That is the same four failures and the same missing-module suite
  as red-3, with 17 passing. The output is saved verbatim at
  `/home/matt/Development/helio/.concertino/runs/HEL-1025/evidence/.concertino/scratch/HEL-1025/eval-red3-verbatim.txt`.
  The committed artifact still breaks the rule (Change Request 1). red-1 says it is a `tail -40` "unedited" and red-2
  looks raw, so neither is flagged.
- CONSTRAINTS: `[]`. Nothing to check.

### Phase 2: Code Review — FAIL

Gates, my own fresh runs in WORKTREE_PATH after `cd frontend && nice -n 19 npm ci`:
- Every pre-commit hook step except root `npm run lint` passed (exit 0): repo-integrity, typecheck, e2e-types,
  helio-mcp-types, format:check, schemas, spec-structure, openspec (+selftest), ci-complete-needs, dependabot (+selftest),
  cloud-run-cpu (+selftest), scala-quality, test-temp-dir-hygiene (+selftest), e2e-evidence-paths (+selftest),
  e2e-user-cleanup (+selftests), e2e-guard-boot-wait (+selftest), prune-orphan-conversations selftest, no-credential-leak
  (+selftest), eslint-ts-rules (+selftest), api-url-guard (+selftest), tokens (+selftest), e2e-shard selftest.
- `npm run lint`: 24 errors, all in the gitignored rendered `scripts/concertino/**/*.cjs` (CON-313). None are in this
  diff, and `git ls-files scripts/concertino` is empty. `npx eslint --max-warnings=0` on the changed frontend files
  passes.
- `npm test` (lane DB exported): root 134 suites / 1382 tests passed; frontend 1313 suites / 13288 tests passed.
- `npm --prefix frontend run build`: succeeded.
- `sbt testFull` (`nice -n 19 sbt -J-Xmx3g`, lane DB, `HELIO_TEST_SHARD_COUNT=6`, shards 0-5): all six green (1838, 2187,
  1928, 2202, 3125, 2274 succeeded; 0 failed). The first run of shard 4 had 4 embedded-Postgres failures (SQL TLS
  connect, migration seed rows). They overlapped a concurrent `npm ci` on this machine and are unrelated to the diff.
  A solo rerun of the same shard was fully green. This is environmental load, not a finding.
- Skipped hooks (CON-185): all three commits use `-n`, and each commit message says so and why (CON-313). The red
  commit also cites the red-by-design jest step. Disclosed. My gate run above covers the content.

Findings:
1. **Inline FQN, CONTRIBUTING.md "Imports & Qualifiers" (line 70) [mechanical]:**
   `backend/src/main/scala/com/helio/domain/connectors/ConnectionTestFailure.scala:109` uses
   `_.isInstanceOf[java.net.ConnectException]` inline. `check:scala-quality` does not list `java.net`, so it misses this
   case, but the rule ("never inline a fully-qualified name when an `import` would do") still applies.
2. **Detached doc comment (readability):** `backend/src/main/scala/com/helio/services/sources/ConnectionTest.scala:21-26`.
   The original scaladoc of `run` ("Calls `connector.testConnection(config)` and maps ...") now sits on
   `private val log` (line 27), because the new `log`, `Markup` and `restUserFacing` members were inserted between that
   doc and `def run` (line 40). `run` has lost its documentation, and `log` now carries a wrong one.

Otherwise:
- The design is followed closely.
- Redaction, the bounded excerpt, the `<`/`>` drop and the registered-only reason phrase each have tests, and
  `mutations.txt` shows them killing mutations (M1-M8).
- The deadline race is sound: the answer is settled before `expired` flips.
- New files are well under the ~400-line limit. The largest is `ConnectionTestFailureSpec.scala` at 183 lines;
  `RestRequestIssuer.scala` grows 214 → 252.

### Phase 3: UI Review — PASS

Shared Playwright MCP browser: its only page was on another lane's port (`localhost:7608`), so I did not navigate it. I
ran the check in a separate headless Chromium (the main checkout's `playwright` library) against port 6457 only. I used a
lane-DB user and a connector whose base URL is `http://google.com`, a public upstream that answers 301 with an HTML body.
The SSRF guard blocks loopback, so a public upstream is the legitimate route. It sends one harmless GET, with no
credential.

- Happy/failure path, both themes (`html[data-theme]` confirmed light and dark):
  - `/connectors` at 1280 px: the inline error is one line (636×15 px) with the readable 301 sentence and no markup.
  - `/connectors` at 390 px, Actions menu → Test connection: the toast reads `Connection to "Google redirect" failed: The
    server answered HTTP 301 (Moved Permanently). It redirects to http://www.google.com: check the base URL.` It is
    340×110 px, `scrollWidth` 390 (no horizontal overflow), and auto-dismisses after about 10.4 s.
  - Add Source modal at 1280 px and at 390 px: the same inline sentence.
- Console: the only error is the `401` of the pre-login session probe on `/login`. There are none during the tested flows.
- Accessible names: the `Test connection` button and the Actions menu item resolve by role and name. Neither is changed by
  this diff.
- Evidence:
  - `/home/matt/Development/helio/.concertino/runs/HEL-1025/evidence/.concertino/scratch/HEL-1025/eval-ui/connectors-1280-dark.png`
  - `/home/matt/Development/helio/.concertino/runs/HEL-1025/evidence/.concertino/scratch/HEL-1025/eval-ui/connectors-390-light.png`
  - `/home/matt/Development/helio/.concertino/runs/HEL-1025/evidence/.concertino/scratch/HEL-1025/eval-ui/addsource-390-dark.png`
- Deferred to the skeptic as design judgment, not a mechanical rule:
  - The 10 s failure-toast duration against DESIGN.md §7 "auto-dismiss ~4s".
  - At 390 px in the Add Source modal, the three-line inline error sits partly below the scroll area's fold, behind the
    sticky footer. Its layout is unchanged from main.

### Overall: FAIL

### Change Requests
1. **Replace `openspec/changes/readable-connection-test-errors/red-3-frontend-unchanged-code.txt` with verbatim runner
   output.**
   - How: run the red frontend suites on a `git worktree add --detach` of 040ce4290, with a fresh `npm ci` in its
     `frontend/`. Use the command recorded in the file, and add `AddSourceModal.restApi` if you want the Add Source path
     in it.
   - Save stdout unedited. Use the Write tool if redirects are off-limits. The evaluator's verbatim run at
     `/home/matt/Development/helio/.concertino/runs/HEL-1025/evidence/.concertino/scratch/HEL-1025/eval-red3-verbatim.txt`
     shows the expected result.
   - Drop the "abbreviates" note. Remove the detached worktree afterwards.
   - Commit it as a red-evidence correction. It cannot go into the red commit itself now, so say so in the PR body.
2. **`backend/src/main/scala/com/helio/domain/connectors/ConnectionTestFailure.scala:109`:** add
   `import java.net.ConnectException` at the top, with the other `java.*` imports, and use
   `_.isInstanceOf[ConnectException]`.
3. **`backend/src/main/scala/com/helio/services/sources/ConnectionTest.scala`:** move the `run` scaladoc (current lines
   21-26) back so it sits directly above `def run`. Put `private val log`, `private val Markup` and `restUserFacing`
   (with its own HEL-1025 doc) either above that doc block or below `run`.

### Non-blocking Suggestions
- `ConnectorsPage.testConnection.test.tsx` does not assert the toast's `duration` (`TEST_FAILURE_TOAST_MS`, added in
  ed88d3374). One `expect(toast.duration).toBe(10000)` would pin it.
- No test fails if `.map(ConnectionTest.restUserFacing)` is removed from the `connectorId` branch of
  `SourceInferTestOps.testRest`. The route spec only drives the bare-URL branch, and M6 mutates the function, not its
  wiring. A route case by `connectorId` would close this gap.
- A hung upstream that later fails at the client idle timeout runs `runTest`'s `recover` after the deadline already
  answered. That logs a second `REST connection test failed ... exception=` warn line for the same test. The answer is
  unaffected. You could skip the log when `expired.get`.
- Follow-up candidate (MINOR, already noted in the plan): the same raw-body `HTTP <code>: <body>` text still reaches the
  source `fetchError` and the run `error_log`. The driver files it, not the lane.
