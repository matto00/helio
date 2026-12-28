## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed: 755c10cd2b7724a79604be0ed40be6198d114828 against base 0ad269da65fba753b9156047a5baa12b009ea410.

### Phase 1: Spec Review — PASS

Issues: none that block.

- All three acceptance criteria are met. A run, a dry run, a step preview and a scheduled run show the fixed texts. Each status is chosen in
  design D2 and tested. No flag changed.
- Tasks are ticked and match the diff. No migration, nothing of HEL-2293 (C2). Commits are local (C4).
- Red first (C3): `red-run/backend.txt` in b55362eda has 8 failed and 1 passed. The passing one is the `403` guard. The route spec was not
  changed afterwards, so the later green is the same spec.
- Spec delta: both MODIFIED requirement names exist in the canonical spec. `source-read-limits` does not contradict the new statuses.

### Phase 2: Code Review — PASS

**Gates.** The 18 passing records carry code key `c85512fc...`. `gate-run.sh check` answered REUSE at the current HEAD for the four I asked
(backend shards 0, 3 and 7, and lint). Every log's checksum matches its record. I read the logs.

- Backend: 8 of 8 shards, 16,649 passed, 0 failed, 0 suites aborted. The 26 cancelled tests are measurement or environment-gated ones, none
  about Sheets.
- The four changed Sheets specs, the new messages spec and `RestClientCredentialsDriverSpec` all appear in the logs.
- Lint, typecheck, format, helio-mcp types, OpenSpec hygiene, spec structure, strict validate and Scala quality pass.
- Jest: 158 frontend Sheets tests and 19 helio-mcp tests pass. The one failed record (`npm --prefix helio-mcp test`) is a missing script
  name; the corrected command passed.
- `npm --prefix frontend run build` was not run. Only a test fixture string changed under `frontend/`, and it is type-checked.

**Spot check.** I ran `GoogleSheetsReadMessageSpec` in a throwaway checkout of 755c10cd2: 9 of 9 passed. I then added `sample` and `infer` to
its surfaces as a probe (not committed; the checkout is removed). For all six causes both answered the exact text, with `422`, or `503` and
`Retry-After: 10` for the token endpoint failure, and leaked nothing.

**The questions asked**

1. *Can a registered text hold upstream content, a token, a sheet name or an address?* No. Twelve texts are constants. The other three take an
   `Int` that is a position (`index + 1`, `index + 2`). `isMessage` compares whole texts, or a full match with `\d+` only. An upstream text always
   starts with `HTTP <code>:`, and `HTTP 500: <our text>` is tested as not recognised. The duplicate-column text, which quotes the sheet,
   stays unregistered and is tested.
2. *Can the two guards fail?* Yes. The mutation logs show a dropped registration, a new constant, an interpolated literal and a plain
   literal each turning the named test red. The reflection guard also pins the number of texts, so it cannot pass on an empty list, and a
   stale exemption is red. Limits: the scan covers five named files, and only literals with two or more spaces.
3. *Can the `401` mapping touch a connector that is not `oauth2`?* No. `RestSignInRepeat` checks the connector's auth type as well as the
   mark, and the mark is attached only for `oauth2` and client credentials. A bearer `401` is pinned byte for byte
   (`GoogleSheetsDriverReadSpec`, "leave a bearer connector's error text byte-identical"); a client-credentials `401` keeps `HTTP 401`. An
   `oauth2` connector with another provider is refused before any request, so the Google text cannot appear for it.
4. *Was coverage weakened by moving token-echo cases from `401` to `403`?* No. Both statuses take the same `RestTokenRedaction.scrub` path,
   so `403` still proves redaction in the read, the test, inference and the log. The `401` cases were kept and are stricter: they assert the
   whole text, and that the token is in no log line.
5. *Does `GET /api/data-sources/:id/sample` need a test?* Not to pass. It loads through the same `EngineSourceLoadOps` branch as a dry run
   and maps through the same `SourceReadRefusal`; the endpoint's own limit mapping has tests, and my probe confirmed the Sheets behaviour. See
   suggestion 1 for the cheap version.

**Standards.** No inline qualified names, no dead code (the unused `OffMessage` alias was removed), no file past 400 lines (`SourceReadLimits.scala`
is 398). The `SourceReadLimits` edit is as small as asked. Test rules: no browser test, an existing fixture was extended, and the new spec is
named by feature.

Issues: none that block.

### Phase 3: UI Review — N/A

No frontend source, route definition or schema changed; only a fixture string in one test. The delta spec changes a message and a status, and
the frontend shows that text as it receives it. No server was started.

### Overall: PASS

### Non-blocking Suggestions

1. The delta names `sample` as a direct read. One assertion in one existing case (for example the `503` case) would pin it. Do not add it to
   `surfaces(...)`: the source-fetch limit is 30 requests per window per user, and my probe hit `429` in the sixth cause when I did. The
   committed spec shares that budget, so future cases there should be added with care.
2. The delta says a plain REST source with `rowShape: header_row` answers these shape texts the same way. No route test shows it. It
   follows from the shared producer and a recogniser that only sees the text, and `HeaderRowLimitRoutesSpec` covers the same path for the
   header limits. My own probe of it could not run, because the fixture gives the routes and the driver different credential keys. One case in
   `HeaderRowLimitRoutesSpec` would be the cheap place.
3. `GOOGLE-SHEETS.md` point 6 says `GoogleSheetsMessagesSpec` "fails for a text written elsewhere". It fails for a sentence written in the five
   scanned files. Saying so would stop a reader from trusting it for a new file.
