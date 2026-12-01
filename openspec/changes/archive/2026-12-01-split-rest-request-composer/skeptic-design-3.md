## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 3f571fff1abbd2b7f1e2917478dea643800e81c5 (planning artifacts untracked in the change dir).

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=task/split-rest-request-composer/HEL-1903`.
- **Round-2 CRs resolved**:
  - CR1: tasks.md 1.1 now lists `api/routes/sources/DataSourceRoutesSpec`. I counted the enumerated list myself:
    domain/connectors 9 driver specs + RestPagedFetchDeadline, RestPaginationFormSeam, RestPagination,
    ConnectorAuthShape, RemoteErrorBodyPrefix, RemoteErrorText (15); services/pipelines 4; services/sources 5;
    services/proposals 1; api/routes/pipelines 1; services/assistant 1; api/routes/sources 1 = **28**. tasks 1.1,
    tasks 3.3 and design D6 all say 28. They agree.
  - CR2: design D1 now keeps the original names (`composeRequest`, `buildEphemeralRequest`, etc.) and says that comments
    citing them stay valid. Grep confirms the only references outside the driver are comments and test description
    strings (SourceService.scala:135,394; model.scala:369; ContentSourceSupport.scala:143; RestApiConfigSpec:8;
    RestApiConnectorDriverBodySpec:36,169,171; ErrorCapSpec:20,47,50; and others). No code calls any moved private method.
- **Spec-list completeness, re-derived cold**: for every test file that mentions RestApiConnectorDriver, RestPag*,
  RestResponseReads, RemoteErrorText, ConnectorAuthShape or joinUrl, I counted server bindings, `fetchOverride` uses and
  `new RestApiConnectorDriver`. Every file that binds a localhost server and builds a driver is on the list. Every
  REST/remote-error/auth-shape file in `domain/connectors` test is on the list. I checked the unlisted files that
  mention localhost:
  - ConnectorRepositorySpec binds a server but calls it with `java.net.http.HttpClient`, not through the driver.
  - SourceServiceSpec, SourceSampleServiceSpec, PipelineRunRoutesSpec and PipelineApplyProposalRollbackSpec use
    localhost for SQL or a CSV URL, or go through `fetchOverride`.
  - ApiRoutesCorsErrorHandlingSpec uses it only as a CORS origin.

  The set is the right full set.
- **Driver block map and sizing** (`cat -n`, `wc -l` = 626): the line ranges match:
  - `joinUrl`: 102-110
  - composition: 153-276
  - `toRows`/`toRowsEither`: 291-332
  - issuer: 334-419
  - `buildEphemeralRequest`: 552-573

  Removing composition (~124 + 22 + ~5 for the `joinUrl` body after the D2 delegate, plus blank lines) leaves about 472.
  Removing the issuer as well (87 lines, about 2 back for the `issuer` val) leaves about 388, which is 400 or under.
  New files: the composer is about 170 lines and the issuer about 100, both well under 400. The D5 fallback is
  well-specified if the real count lands higher.
- **Behaviour preservation**:
  - Implicits: the issuer methods resolve today against the class-level `ec`/`mat` (derived from `system`). They do
    not use the per-method `implicit ec` parameters of `testConnection`/`inferSchema*`/`fetch`, so D3's derivation
    reproduces the same binding. `Materializer(system)` returns the system-wide materializer.
    `RestResponseReads.countWithinLimit` needs `(implicit system, mat, ec)` and `errorText` needs `(implicit mat, ec)`.
    The D3 constructor `(implicit system)` and the derived vals supply all of these.
  - Log category: the driver logger is `getLogger(getClass)`, and no subclass or anonymous subclass of the driver
    exists. No REST spec captures logs by category: the ListAppender users are all patchsets/pipelines/panels specs
    unrelated to REST. D4's `classOf[RestApiConnectorDriver]` therefore preserves the category exactly.
  - `issuePage` defaults are preserved per D3. The RestPagedFetch lambda passes all three arguments explicitly.
  - `injectAuthQueryParam` is still needed by the driver (fetchPaged's per-page auth). D1 makes driver-called entry
    points `private[connectors]`, which covers it.
  - Public surface: SourceService calls `connector.joinUrl`/`toRows` on the driver. D2 and D5 keep both as delegates.
  - No `-Werror`/`-Xfatal-warnings` in build.sbt, so a leftover scaladoc `[[composeRequest]]` link cannot break the build.
- **Red-proof plan**: it is meaningful for a verbatim move. A mutation inside the moved code that the unedited specs
  catch proves the specs exercise the new seam. Both suggested mutations are covered by existing assertions:
  - Dropping the `filterNot` in `injectAuthQueryParam` is caught by RestApiConnectorDriverQueryParamsSpec ("the auth
    query parameter replaces (never rides alongside) a source-supplied param of the same name", around lines 188-196).
  - Treating 3xx as success is caught by RestConnectorEgressGuardSpec ("treat a 302 response as an error", where the
    result must be `Left` containing "302").
- **AC coverage**:
  - AC1 is covered by tasks 1.1 and 3.3: the same 28 files run before and after, with per-suite non-zero counts (R17).
    Task 3.4 adds an empty `git diff <base> -- backend/src/test`.
  - AC2 is covered by tasks 2.3 and D5: `wc -l` 400 or under for the driver and every new file.
  - "Line guide" is read as CONTRIBUTING.md:24's ~400 split threshold, which matches the ticket's own "400-line guide".
- **Scope**: moving the issuer beyond the named `RestRequestComposer` is a sizing correction forced by AC2. It is
  documented in Planner Notes and premise-validation.md. Same package, no behaviour change. `skip_specs: true` is
  correct: there is no API, schema or config delta.
- **Placeholders/contradictions**: none found across ticket, proposal, design and tasks.

### Verdict: CONFIRM

### Non-blocking notes

- D3 does not state the visibility of the issuer's methods. The driver must be able to call `issuePage`/`issueAndParse`/
  `issueTest`, so make them `private[connectors]` (or public on the `private[connectors]` class), and keep
  `guardedPoolSettings` `private`. The compiler will force this anyway.
- After the move, several driver imports become unused (`Authorization`, `OAuth2BearerToken`, `RawHeader`,
  `ConnectionPoolSettings`, `Http`, `StandardCharsets`, possibly `QueryParams`). Prune them so the driver's line count
  is honest. Update the driver scaladoc `[[composeRequest]]`/`[[issueAndParse]]` links as D1 permits, or leave them;
  neither is fatal.
- Record the actual post-move `wc -l` for every file in evidence. Apply D5 only if the driver is genuinely over 400.
