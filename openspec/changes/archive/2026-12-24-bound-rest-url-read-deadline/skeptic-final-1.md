## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed commit `29fba8fc656aad41d2b74ed2e493523b3413643d` against live base `3bb55c6700161bbf4714f38dbf31b568900c1cbf`.

### What I verified (with evidence)

I read the whole production diff, and ran my own probe spec together with the branch's new specs and the guard, pinning and
object-fetch specs in a throwaway detached worktree (since removed): 116 tests, 115 passed. The one failure is a wrong
expectation in my probe: it expected `fetchUrl` to wait on a trickled 500 body, but the code correctly refuses on the status
in 5 ms. An earlier run had 7 failures, all from my probe's own inputs (an opt-in limit over the 16 MiB maximum, an `ftp` URL
that the request builder rejects by throwing, code this change does not touch).

- **AC1, one deadline.** Stalls the committed specs do not cover, each with a 1.5 s deadline: a trickled chunked body, a 500
  with a trickled body, endless `100 Continue` answers, a body one byte short, and a 20 MB request body the server never reads.
  Each of the first four was run through GET, POST, opt-in read, paged opt-in read, connection test and `fetchUrl`. Every read
  that had to wait ended at 1.51 to 1.64 s with the curated error. The committed silent, trickled-header, trickled-body and
  TLS-handshake cases pass too.
- **AC2, closed and released.** In every one of those cases the server saw the close, exactly one connection was accepted, and
  slot, body pool, parse pool and permit were free.
- **AC3.** From the code: `hold.releaseAll` waits for `ended`; the permit waits for `reads.idle`, which covers the paging loop
  and every exchange. The last-resort timer completes only `answer`, never `ended`. A paged opt-in read stalled on page 2
  answered at 2017 ms with the permit free at the same reading. The two tests that force "answered but not ended" pass, and
  mutations 04 and 05 turn them red.
- **Races.** 180 answers aimed at the deadline (107 succeeded, 73 failed, every failure "Request failed") beside 240 concurrent
  POSTs to the same address: no hang, no wrong body, no capacity left held, no neighbour failure.
- **Reuse.** 26 sequential requests (12 MB opt-in, chunked, POST) used one connection. 200 of 200 POSTs succeeded against a
  server that closes after each answer.
- **No pool build-up.** 150 aborted requests peaked at 243 Pekko pools and fell to 0 in 34 s.
- **Guard and pinning unchanged.** `ContentSourceEgressOps`, `isBlockedAddress`, `defaultResolveHost` and `pinnedTransport` have no
  diff. Host lookup answers A, B, A, blocked, with a warm connection to A: each request reached the address validated for it, the
  blocked one was refused, one lookup per request, `Host` kept the name. The production defaults refuse 127.0.0.1, localhost and
  169.254.169.254 on all three entry points with no connection made.
- **Redirects.** A 302 was followed by none of GET, POST, paged read, connection test or `fetchUrl`; the target saw no connection.
- **AC4.** `red-run/rest-read-deadline-red.txt` shows 26 of 28 red on unchanged code. All 13 mutation outputs contain failures of
  the test they name.
- **AC5.** My own search of `backend/src/main` for HTTP, JDBC, socket, Google SDK and Spark clients found no client missing from
  `outbound-clients.md`. The timeouts it gives for Claude, Resend, OAuth and Sheets match the code. The measured SQL claim is no wider
  than its probe: it names the four dialect and TLS cases, the 25 s watch, and says what was not measured.
- **Constraints.** BigQuery keeps its own remaining time (`BigQueryReader.bodyTimeout`), no migration, HEL-2239's files untouched.
  `openspec validate --strict`, `check:scala-quality` and `check:openspec` pass.

Not re-run by me: the full backend suite. I rely on the executor's saved shards and on evaluation-1 for it.

### Verdict: CONFIRM

### Non-blocking notes
- `outbound-clients.md`, Google Sheets OAuth row, "Held meanwhile": the cell is true but incomplete. The token refresh runs inside
  `gated` (`RestApiConnectorDriver.fetchWithRetry` and `fetchPaged`, through `credentialFor`), so an opt-in read holds the shared
  large-read permit, and a run holds its rows claim, while Google is slow. From reading the code, not measured. The host is
  fixed (Google), so a user cannot aim it. Worth a one-line correction, since this list feeds the follow-ups.
- `outbound-clients.md` cites `RestRequestIssuer.scala:154`; after cycle 2 the call is at line 161.
- The SQL row's "after TCP, nothing" is qualified only further down the file (pgjdbc's 5 s SSL response timeout in `verify` mode).
- Follow-up already visible in the list, BUG, Medium or above: a user-chosen SQL host that accepts TCP and stays silent holds a
  thread and the rows claim with no bound. It is the same class of defect as this ticket and correctly out of its scope.
