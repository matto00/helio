## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `d796a2260d9df8809f91cd05e736dbe45ef2fed8`. The diff base was resolved live with `resolve-review-base.sh`
(exit 0): `4255c89957454ba98fa1f6d4c6bc9efebef93c28`, which is the current origin/main. The spawn-cwd guard printed
READY. The reviewed worktree was clean before and after this review, and I modified no code in it.

### What I verified (with evidence)

**Merge from main.** The files main changed (`bc6eafd4b..4255c8995`) and the files this branch changed have no file in
common (`comm -12` is empty), so the evaluator's cycle-2 gate runs still apply to the code at this HEAD.

**AC1: an HTML or non-JSON body never appears verbatim.**
- The message is built in `ConnectionTestFailure.forStatus`. It uses the status code and Pekko's registered reason
  phrase, never the reason text the server sent.
- The body can contribute only one string from a JSON object. That string is redacted, put on one line, capped at 160
  code points, and dropped if it contains `<` or `>`.
- `ConnectionTest.restUserFacing` is a final guard on both REST branches of `SourceInferTestOps.testRest`. All REST
  consumers go through those branches: the route, the inline affordance, Add Source, the toast, and the assistant tool
  (`AssistantToolExecutor:204`).
- Live check on the running lane app (port 6457, lane DB `helio_hel1025`), using real upstreams:

  | Upstream                         | Message returned                                                                                       |
  | -------------------------------- | ------------------------------------------------------------------------------------------------------ |
  | google.com (301, HTML body)      | `The server answered HTTP 301 (Moved Permanently). It redirects to http://www.google.com: check the base URL.` |
  | httpbin 404 (HTML body)          | `... HTTP 404 (Not Found). Check the base URL and path.`                                               |
  | httpbin 503 (HTML body)          | `... HTTP 503 (Service Unavailable). The server had an error: try again later.`                       |
  | api.github.com 401 (JSON body)   | `... HTTP 401 (Unauthorized). Check the connector's credential. It said: "Bad credentials".`          |

  None of the messages contains markup.

**AC2: the message names what failed and why.** Live results:
- expired.badssl.com and self-signed.badssl.com: the TLS message.
- An `.invalid` host: the SSRF guard's existing curated text, `Could not resolve host '...'`.
- Every status above carries its hint.
- Refused connections and the deadline are covered by the route spec against real local servers. I ran it myself.

**AC3: the detail is still available.** The backend log has one warn line per failure, with host, connector id,
status or exception class, content type, and a redacted, markup-free excerpt. Examples: `.concertino-backend.log`
lines 91 (google 301, with connector id), 98 (github 401) and 99 (SSLHandshakeException). The bearer token I sent
(`ghp_fakeTokenValue123`) appears 0 times in the log.

**AC4: both paths show the same message.**
- `connectionTestErrorText.ts` is the single source of the text. Both `TestConnectionAffordance` and
  `ConnectorsPage.handleTestConnectionFromMenu` use it.
- The live inline text at 1280 px is byte-identical to the toast's text after the toast's
  `Connection to "Google redirect" failed: ` prefix.

**Gates I ran myself on this HEAD:**
- sbt `ConnectionTestFailureSpec`, `ConnectionTestFailureWireSpec` and `DataSourceRoutesConnectionTestErrorsSpec`: 41
  of 41 passed.
- sbt `RestApiConnectorDriverErrorCapSpec`, `RestApiConnectorSpec`, `RestRateLimitRetrySpec` and
  `AssistantToolExecutorRemoteErrorCapSpec`: 60 of 60 passed. These are the existing specs that were changed. The edits
  change only the connection-test assertions. Every fetch-path assertion is unchanged, so no fetch coverage was
  weakened.
- After `npm ci`, jest on the four changed frontend suites: 25 of 25 passed.
- For the full `sbt testFull` (6 shards) and the full jest run I relied on the evaluator's pasted per-shard counts in
  evaluation-2. They match `eval2-shard*.txt` in scratch.

**Red evidence.**
- `red-2-route-spec-unchanged-code.txt` is raw sbt output: logback banner, embedded Postgres initdb lines, and
  `*** FAILED ***` lines that contain the actual raw `HTTP 301: <html>...` strings, ending with `8 TESTS FAILED`.
- `red-1` declares itself an unedited `tail -40`.
- `red-3` was verified byte-identical to a fresh verbatim run by the evaluator.
- The red evidence is genuine.

**Mutations are real.** I re-applied two of them myself, M3 (no whitespace parts of header values) and M9 (no
`restUserFacing` on the connectorId branch). I did this in a detached scratch worktree of d796a2260, which I removed
afterwards. The result was exactly the failures `mutations.txt` claims:
- M9: `Some("HTTP 500: <html>raw upstream page</html>") was not equal to Some("The connection test failed.")`
- M3: the wire-spec excerpt became `bad token tok-wire-9f8e7d`, and both unit redaction tests failed.

The result was 4 failed and 37 passed. Every other mutation in the file names a test, and I confirmed each of those
tests exists in the named spec.

**UI.** I ran a headless Chromium (not the shared MCP browser) against port 6457 only, in light and dark
(`data-theme` confirmed for each), at 1280 and 390 px. I looked at the screenshots myself:
- `/connectors` at 1280 px: the inline error is a single line in the error text colour under `Test connection`, with
  the same treatment as before.
  `/home/matt/Development/helio/.concertino/runs/HEL-1025/evidence/.concertino/scratch/HEL-1025/skeptic-ui/connectors-1280-dark.png`
- `/connectors` at 390 px: the standard error toast, 340x110, with no horizontal overflow (`scrollWidth` 390). It was
  shown for 10357 ms in light and 10368 ms in dark.
  - `/home/matt/Development/helio/.concertino/runs/HEL-1025/evidence/.concertino/scratch/HEL-1025/skeptic-ui/connectors-390-light.png`
  - `/home/matt/Development/helio/.concertino/runs/HEL-1025/evidence/.concertino/scratch/HEL-1025/skeptic-ui/connectors-390-dark.png`
- Add Source:
  - `/home/matt/Development/helio/.concertino/runs/HEL-1025/evidence/.concertino/scratch/HEL-1025/skeptic-ui/addsource-1280-light.png`
  - `/home/matt/Development/helio/.concertino/runs/HEL-1025/evidence/.concertino/scratch/HEL-1025/skeptic-ui/addsource-390-dark.png`
- No CSS or component changed. There are no new tokens and no one-off UI.
- The only console error is the existing 401 from the pre-login session probe.
- No evidence here depends on mtime ordering.

### Rulings on the judgment calls

**(a) 10 s failure toast.** This is a sound, documented exception, not a violation.
- DESIGN.md §7 describes toasts as transient with an auto-dismiss of about 4 s. That is a description of the default
  (`DEFAULT_DURATION = 4000`), and the codebase already overrides it: `LONG_TOAST_DURATION_MS = 12000` in
  `undoToast.ts`, and sticky `duration: 0` toasts.
- The new toast is about 25 words of instruction. 4 s is too short to read that.
- The toast is still transient, and the constant carries a comment giving the reason.
- Missing: a test that asserts the duration (non-blocking note 1).

**(b) Prefixed toast and AC4.** AC4 is met. The normalized message is identical on both paths. The prefix only names
the connector, because a toast is detached from its row and can outlive the menu that opened it. Without the prefix
the toast would lose information the inline error gets from its row.

**(c) Add Source inline error below the fold.** This exists on main and was not introduced here.
- At 390 px, and also at 1280 px (`addsource-1280-light.png`), only the first line of the error shows above the sticky
  footer until the user scrolls.
- The modal's layout is unchanged by this PR. On main the same slot would hold up to 500 characters of markup, so this
  PR makes it better, not worse.
- This is a follow-up candidate, not a blocker.

**(d) Over-redaction.** Acceptable. It fails safe, and the PR notes disclose it.
- Redaction is by value, with a 4-character floor, so a JSON message word that equals a header part (`Bearer`,
  `application/json`) or a query value (`json`, `users`) becomes `[redacted]`.
- The cost is an occasionally blanked word in a secondary sentence. Narrowing the redaction would risk leaking a
  credential.

**(e) Duplicate warn log line.** Cosmetic and operator-only.
- After the deadline has answered, a late transport failure goes through `recover` and logs a second line.
- The user-facing answer is unaffected: `tryComplete` lets only the first result through.
- Non-blocking.

### Verdict: CONFIRM

### Non-blocking notes

1. `frontend/src/features/connectors/ui/ConnectorsPage.testConnection.test.tsx`: assert `duration: 10000` on the failure
   toast. Right now a revert to 4 s would pass every test.
2. `RestRequestIssuer.runTest` `recover`: skip the log line when `expired.get` is true, to avoid the duplicate warn
   line after the deadline.
3. The 401/403 hint `Check the connector's credential.` also appears for a bare-URL (ephemeral) test, which has no
   connector (live: api.github.com). Wording such as "Check the credential." would fit both cases.
4. On a TLS failure, the warn line includes the full stack trace (log lines 99-168). That is noisy but harmless.

### Follow-up candidates (for the driver to file, not filed)

- MINOR: the Add Source modal does not scroll a `Test connection` inline result into view. Its second line sits behind
  the sticky footer at 1280 and 390 px. This exists on main.
- MINOR: source refresh `fetchError` and run `error_log` still store `HTTP <code>: <first 500 chars of body>`. The
  evaluator raised this too, and the proposal excludes it as a non-goal.
- MINOR: redaction blanks ordinary words that equal a non-secret header value or query value. Consider skipping auth
  scheme words and well-known non-secret headers (Accept, Content-Type).
