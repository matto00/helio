## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD `7f2053f8accec01cddd1178740d470ceccbbb423` against the live base `b6cbf00bdaf5256a1fa9d919a26450d201fec7ef`
(resolve-review-base.sh, exit 0). Spawn-cwd guard: `READY`. I judged the whole change from the diff, not only the round-1 fixes.

### What I verified (with evidence)

**Gates, re-run fresh by me**
- `nice -n 19 sbt -J-Xmx3g testOnly` on the 6 new/changed backend specs plus `RestApiConnectorDriverBodySpec`: 7 suites, 62 tests,
  0 failed, "All tests passed". Raw output:
  `/home/matt/Development/helio/.concertino/runs/HEL-1717/evidence/.concertino/scratch/HEL-1717/skeptic-final-2-backend.txt`
- `npm ci` (exit 0), then jest (3 workers) on connectorHeaders, ConnectorAdvancedSection, ConnectorModals, KeyValueListField,
  ConnectorsPage, InlineConnectorSetup, ConnectorSelectField and RestSourceForm: 10 suites, 78 tests passed. Raw output:
  `/home/matt/Development/helio/.concertino/runs/HEL-1717/evidence/.concertino/scratch/HEL-1717/skeptic-final-2-jest.txt`
- eslint `--max-warnings 0` on `src/features/connectors`, `src/features/sources/ui/forms` and the e2e spec: exit 0. `npm run typecheck`: exit 0.
  `prettier --check` passes on the same paths.
- File length: no file the PR creates or grows passes 400 lines. The largest are `ConnectorModals.headers.test.tsx` (256),
  `ConnectorEntityService.scala` (204), `e2e/hel1717-…spec.ts` (172) and `CreateConnectorModal.tsx` (164).
- Red evidence is raw runner output. `red3-jest.txt` contains jest's ANSI-coloured DOM dump and "5 failed, 97 passed".
  `red3-e2e.txt` contains Playwright's own `✘` lines and "2 failed, 1 passed". The earlier `red*-backend.txt` files are raw sbt output.

**AC 1: the Linear done-when**
- `ConnectorCustomHeadersDoneWhenSpec` (read in full) creates the connector through the real `ConnectorEntityRoutes` with
  `Content-Type: application/json` in `defaultHeaders`. It then reads a POST `/graphql` source through `RestApiConnectorDriver.fetch`
  on the test-only localhost seam, against an in-process stub that answers 400 unless the request carries the JSON media type (POST)
  or `apollo-require-preflight: true` (GET). The spec passed in my run.
- The evidence is labelled honestly. The Scaladoc, design D3/D8 and task 4.6 all say the spec is a guard that is green on main, and
  that the POST leg cannot tell the feature apart from its absence. They also say the running app has no localhost egress seam and
  that the real-Linear check is left to the owner. The parts that are new were proved red first: validation, the D2a merge, D3
  Content-Type precedence, the D4 lenient read and the UI. That is the honest limit of what can be proved without a real
  credential. I accept it.
- UI to stored config, in the running app: I created "Linear stub" in the Add modal with `Content-Type: application/json` under
  Advanced. `GET /api/connectors` then returned `config.defaultHeaders = {"Content-Type":"application/json"}`, with `authType` and
  `implicit` intact.

**AC 2: existing connectors behave the same**
- `RestRequestComposer.scala:52-64`. With empty `defaultHeaders`, `connectorDefaults` is empty and `connectorCtType` is `None`, so
  `entityContentType == parsedCt` and `mergedHeaders == resolvedHeaders`. This is the same as the old `Map.empty ++ resolvedHeaders`.
  The credential filter (`:71-74`) is unchanged.
- When there is no name collision, the case-insensitive merge equals the old `++`. The behaviour change for a legacy raw-API row that
  holds a valid `Content-Type` default is disclosed in design D3 and in the api-contract skill.
- Create without `defaultHeaders` returns `Right(config)` unchanged (`ConnectorHeaders.validate`, `None` branch). PATCH without
  `config` keeps `existing.config`.

**Security (live probes against the running app, lane DB, throwaway user)**
- CR/LF value `a\r\nX-Injected: 1` gets 400 "has a value with a line break or NUL character", and the value is not echoed.
- `TE` gets 400 (reserved). The api_key header name in another case (`x-key` against `X-Key`, header placement) gets 400.
  21 headers get 400. A name with a space gets 400. A non-string value gets 400. `Content-Type: json` gets 400.
- The credential can never be replaced. `Authorization`, `Proxy-Authorization`, `Cookie` and the api_key header name are refused at
  write time, and the composer's auth-name filter still lets the credential win for legacy rows.
- Logging: `git grep` of log calls in domain/connectors, services/sources and api/routes/sources found no log line that prints
  request headers or config. Validation messages name the header and never its value.
- Agent surfaces do not carry `defaultHeaders`: `ConnectorEntityProtocol`, `WorkspaceContextProtocol` and helio-mcp `connectorSchema`
  are unchanged.

**UI and design judgment (running app on 7149, both themes, 1280 and 390 px)**
- Advanced is collapsed by default. It uses the shared `disclosure-summary tap-expand-44` recipe and `KeyValueListField`, the existing
  name/value editor, and only token values in its CSS (`--space-*`, `--text-*`, `--app-text-muted`, `--app-error`).
- Keyboard: Tab from the Authentication select lands on the summary, and Enter opens it.
- Round-1 fixes hold. The summary computes to 14px weight 500, between the 16px dialog title and the 12px field labels. Row messages
  render in `--app-error` (dark rgb(241,123,103), light red), with `aria-invalid="true"` and `aria-describedby` pointing at the
  message id on the name input.
- At 390 px the document overflow is 0, no element in the dialog overflows, and the rows stack in the same phone layout the source
  forms use.
- Removing the invalid row re-enables Create and updates the summary count. In Edit, a header-free rename keeps Save enabled.
- Console errors came only from deliberate 400 probes and earlier logged-out 401s, not from the UI flow.
- Screenshots (persisted):
  - Add modal, collapsed, dark theme (the filename says "light" by mistake: the default theme was dark):
    `/home/matt/Development/helio/.concertino/runs/HEL-1717/evidence/.concertino/scratch/HEL-1717/sk2-add-collapsed-light.png`
  - Add modal, open, reserved `Authorization` error, dark:
    `/home/matt/Development/helio/.concertino/runs/HEL-1717/evidence/.concertino/scratch/HEL-1717/sk2-add-open-error-dark.png`
  - Edit modal, collapsed, light:
    `/home/matt/Development/helio/.concertino/runs/HEL-1717/evidence/.concertino/scratch/HEL-1717/sk2-edit-collapsed-light.png`
  - Edit modal, open, case-insensitive duplicate error, light:
    `/home/matt/Development/helio/.concertino/runs/HEL-1717/evidence/.concertino/scratch/HEL-1717/sk2-edit-open-dup-light.png`
  - Edit modal, 390 px, light:
    `/home/matt/Development/helio/.concertino/runs/HEL-1717/evidence/.concertino/scratch/HEL-1717/sk2-edit-390-light.png`
  - Edit modal, 390 px, dark:
    `/home/matt/Development/helio/.concertino/runs/HEL-1717/evidence/.concertino/scratch/HEL-1717/sk2-edit-390-dark.png`
- The dark-theme disabled-button look is out of scope. `connectors-page__btn--primary` is not touched by this diff, and the same
  look shows on the Add modal with an empty form, which is the pre-existing behaviour. In dark it is still distinct from the enabled
  state (muted against bright orange), and the blocking reason is always shown inline in the error colour.

**Cleanup:** I deleted my throwaway user (f0aa1093-…) with `buildUserDeleteSql` by exact id on `helio_hel1717`: 0 users and 0
connectors remain. I stopped the servers with `stop-servers.sh` (`STOPPED ports=7149,10056`).

### Verdict: CONFIRM

### Non-blocking notes
- The value check refuses only CR, LF and NUL, which is what the spec says. Other control characters (`\u0001`, DEL) and non-ASCII
  text are accepted and stored (probe: 201). This is not injection, but RFC 9110 field values exclude controls, and non-Latin-1
  characters may not survive Pekko's header rendering. **MINOR** follow-up candidate: refuse other C0 controls and DEL, and decide
  what to do with non-ASCII.
- `Content-Type: multipart/form-data` without a boundary is accepted by both client and server, since Pekko's parse allows it.
  Harmless edge. **MINOR**.
- Pre-existing `KeyValueListField` behaviour, shared with the source forms: removing a row drops focus to `<body>`, and "Add header"
  keeps focus instead of moving it to the new row. **MINOR** a11y follow-up candidate, not caused by this PR.
- Pre-existing dark-theme disabled primary-button look (evaluator's flag): **MINOR**, out of scope for this PR.
- The aria-labels "Request headers name" and "Remove request headers row" come from the shared component's label pattern. They read
  slightly awkwardly, but are consistent with the source forms.
