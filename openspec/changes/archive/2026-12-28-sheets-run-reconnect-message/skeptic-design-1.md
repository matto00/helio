## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at 0ad269da65fba753b9156047a5baa12b009ea410 (no code change yet; plan files untracked). Evidence is source reading; no sbt run was made.

### What I verified (with evidence)

- `prior-reports.sh`: `READY count=0`. First round.
- Root cause holds. `EngineSourceLoadOps.scala:114` raises `SourceReadLimitException` only when `isLimitError(err)`; `PipelineRunTerminalWrites.scala:107-108` and
  `PipelineRunSupport.scala:44-46` keep that text and turn anything else into "Pipeline execution failed". `SourceReadLimits.scala:120-126` knows only `GoogleSheetsOffMessage`.
- Statuses hold. `SourceReadRefusal` gives 422, or 503 with `Retry-After` when `isBusyError`; unknown is 502. `fromThrowable` carries `busy` to dry run and step preview.
- The D1 table is complete against the producers. I listed every `Left("...")` in `GoogleSheetsRequestGuard`, `RestConnectorResolver`, `RestRowShape` and
  `GoogleSheetsConnectorTokenSource`, plus its `message`. The texts left out (duplicate column, `HTTP <code>:`) quote outside content, so leaving them out is right.
- `invalid_grant` removes the grant row (`GoogleSheetsTokenProvider.refresh`), so the next read says "not connected". True as stated.
- "Reconnect in Add source, under Google Sheets" is achievable. After `invalid_grant` the panel offers Connect. After a `401` it still reads connected and offers Disconnect,
  then Connect (`OAuthGrantPanel.tsx`).
- `Main.scala:246` always wires a token source; `HomeSummaryModel.ErrorLogMax` is 500; the connection test keeps its 200 body and `restUserFacing` passes these texts.
- `SourceReadLimits.scala` is 398 lines, so the D5 edit fits under 400.
- No migration, flag change or HEL-2293 work is planned.
- D3 does NOT hold as written: see change request 1.

### Stated selection criterion

"every fixed Sheets text reaches runs, dry runs and step previews; one list that cannot drift; a chosen status for each."

### Verdict: REFUTE

Two narrow corrections to the artifacts. The approach, the texts and the statuses are sound.

### Change Requests

1. **D3 rests on a mark that an `oauth2` request never carries.** The design says the issuer "marked the request as refused (status `401`, `RestSignIn.mark`)" and that a branch in
   `RestSignInRepeat` is enough. `RestSignIn.mark` only sets a flag that is attached to the request (`request.attribute(Key).foreach(...)`, `RestSignIn.scala`).
   The only `RestSignIn.attach` call in the code is `RestRequestComposer.scala:93`, inside the `case ClientCredentialsRules.AuthType` branch. The `case "oauth2"` branch
   just above it only attaches the redaction. So `first.refused.get` is always false for a Sheets read, and D3 built as described does nothing.
   Revise:
   - D3: say that `composeRequest` must also attach the mark for `oauth2`, and correct the sentence that claims the mark is already there.
   - `proposal.md` Impact and task 1.4: add `RestRequestComposer`.
   - State that an `oauth2` read stays a single request: no repeat and no drop. Today that follows from `issued = None`; it needs a test that counts one request to the fake.
   - Name the surfaces the `401` test covers. The read paths differ (`fetch`/preview, `inferSchema`, `inferSchemaForResolvedConnector`, `testConnection`, the run's `fetchInUnit`
     through the retrier), and the spec delta promises "a read or connection test".

2. **The literal scan in D6 and task 2.4 is not specified well enough to be the guard the ticket asks for** ("a test fails when a Sheets text is not registered").
   As written it scans the producers for `Left("...")`:
   - It would be red on correct code. `RestConnectorResolver.scala` keeps plain REST and OAuth literals (lines 26, 48, 65, 95, 100) that are not Sheets texts.
   - It would miss real drift: interpolated `Left(s"...")` (the form `RestRowShape` uses today for its row and header-cell texts), and literals that are not inside a `Left`, which is how
     `GoogleSheetsConnectorTokenSource.message` holds the three texts this ticket is about.

   Revise D6 to name the files scanned, the literal forms caught (plain and interpolated, inside or outside `Left`), and the exact exemptions: the named resolver texts and the duplicate-column
   text. An exemption must be an exact text, not a file. Task 2.4's "new literal in a producer" mutation must include one interpolated literal and one in `message`.

### Non-blocking notes

- `backend/src/main/scala/com/helio/domain/connectors/GOOGLE-SHEETS.md` point 6 ("Errors") describes only redaction. Add the fixed texts, the statuses and the `401` rule there, beside the skill update in 3.1.
- The comments on `isBusyError` and `SourceReadRefusal` name Twitch as the only outside service that answers 503. Update them if the line budget allows (398 of 400 in the first file).
- The reflection guard must handle the private "place" constant: it is a `String` field but not a message. Say how it is left out, so that a private message constant is not skipped the same way.
- Registering `RestRowShape`'s texts also moves plain REST `header_row` sources from 502 to 422. D1 says so, but the spec delta and the PR text should say it too, since it is wider than Sheets.
