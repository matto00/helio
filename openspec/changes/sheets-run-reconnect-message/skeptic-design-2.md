## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at 0ad269da65fba753b9156047a5baa12b009ea410 (no code change yet; plan files untracked). Evidence is source reading; no sbt run was made.

### What I verified (with evidence)

- `prior-reports.sh`: `READY count=1`; `skeptic-design-1.md` read in full.
- Root cause: `EngineSourceLoadOps.scala:114` raises `SourceReadLimitException` only when `isLimitError(err)`; `SourceReadLimits.isLimitError` knows only `GoogleSheetsOffMessage` among the
  Sheets texts.
- Statuses: `SourceReadRefusal` answers 503 with `Retry-After` for `isBusyError`, 422 for other known texts, and leaves the rest to the caller's 502.
- D1 table: I listed every literal with two or more spaces in the five producer files. Each one is in the table, or is a generic resolver text, the duplicate-column text or a log line.
- D3 now works as written. `RestSignedReads.composed` already passes `Some(credential)` to `composeRequest`, so attaching `s.refused` in the `"oauth2"` branch is enough. `RestRequestIssuer`
  marks the request in both `readReply` (line 216) and `runTest` (line 307).
- Every persisted read passes through `RestSignInRepeat`: `signedAs` (preview, refresh, infer, run, paged, `signedTest`) and `inferComposed` (`inferSchemaForResolvedConnector`).
- One request per read holds: `resolver.credentialFor` builds `ResolvedCredential(_)` for `oauth2` with `issued = None`, so there is no drop and no repeat. `signedTest`'s `signsIn` stays false.
- Clients: no non-test frontend source or helio-mcp code branches on 502, 503 or 422 for a source read. helio-mcp retries 429 only.
- `SourceReadLimits.scala` is 398 lines; D5 changes two expressions and one import.
- `openspec validate sheets-run-reconnect-message --strict`: valid. The two MODIFIED requirements match the live spec's titles and keep its other text and scenarios.
- Acceptance criteria are covered: runs, dry runs and step previews (D6, tasks 2.1), status chosen per text (D1, D2), no flag change. No migration and nothing of HEL-2293 is planned.
- No new browser test is planned, which fits the test rules.

### Stated selection criterion

"every fixed Sheets text reaches runs, dry runs and step previews; one list that cannot drift; a chosen status for each."

### Prior change requests

- skeptic-design-1.md #1: "**D3 rests on a mark that an `oauth2` request never carries.** The design says the issuer "marked the request as refused (status `401`, `RestSignIn.mark`)" and that a branch in
  `RestSignInRepeat` is enough. [...] So `first.refused.get` is always false for a Sheets read, and D3 built as described does nothing."
  - "D3: say that `composeRequest` must also attach the mark for `oauth2`, and correct the sentence that claims the mark is already there." — RESOLVED (D3: "`RestRequestComposer.composeRequest`
    attaches the sign-in mark to an `oauth2` request too; today only the client-credentials branch attaches it"; checked against `RestRequestComposer.scala:89-95`)
  - "`proposal.md` Impact and task 1.4: add `RestRequestComposer`." — RESOLVED (both name it)
  - "State that an `oauth2` read stays a single request: no repeat and no drop. Today that follows from `issued = None`; it needs a test that counts one request to the fake." — RESOLVED (D3 "The read
    stays ONE request ... a test counts the requests"; D6 "one request per read")
  - "Name the surfaces the `401` test covers. The read paths differ (`fetch`/preview, `inferSchema`, `inferSchemaForResolvedConnector`, `testConnection`, the run's `fetchInUnit` through the retrier), and
    the spec delta promises "a read or connection test"." — RESOLVED (D6: preview, refresh, dry run, step preview, run, and "The `401` cause also covers infer and the connection test")
- skeptic-design-1.md #2: "**The literal scan in D6 and task 2.4 is not specified well enough to be the guard the ticket asks for** ("a test fails when a Sheets text is not registered")."
  - "It would be red on correct code. `RestConnectorResolver.scala` keeps plain REST and OAuth literals (lines 26, 48, 65, 95, 100) that are not Sheets texts." — RESOLVED (D6 exempts the resolver's
    generic texts by exact text; a stale exemption is red)
  - "It would miss real drift: interpolated `Left(s"...")` [...], and literals that are not inside a `Left`" — RESOLVED (D6: "every string literal with two or more spaces in it (a sentence), plain or
    interpolated, inside a `Left` or not")
  - "Revise D6 to name the files scanned, the literal forms caught [...], and the exact exemptions" — RESOLVED (five files, both forms and the exemption list are named)
  - "Task 2.4's "new literal in a producer" mutation must include one interpolated literal and one in `message`." — RESOLVED (task 2.4 lists both)

### Criterion drift

Unchanged. Goals carry the same sentence that round 1 recorded.

### Verdict: CONFIRM

### Non-blocking notes

- Literal scan: `GoogleSheetsRequestGuard.scala` holds `"https://sheets.googleapis.com/v4"`. A comment stripper that cuts at `//` also cuts inside that string. It does no harm on today's line, but the stripper
  should respect string literals, so that a later text after a URL is not hidden.
- `RestSignInRepeat`'s and `RestSignIn`'s doc comments say the mark belongs to a client-credentials read. Update them with the D3 edit.
- The new mapping should apply to `Left` results only and test the auth type from the Connector (`ConnectorAuthShape`). A client-credentials read with a `401` must keep its own text; an existing or small new
  assertion should hold that.
- `SourceReadRefusal`'s comment also names Twitch as the only outside service that answers 503; that file has no line limit problem.
- After a `401` the panel still says connected, so the owner must use Disconnect and then Connect. The design says so and passes it to HEL-2293. The PR text should say it too.
