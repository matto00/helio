## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `4f99449f49b86fdf15fd373581186dcc631df3ce` (518b835b7 red, 4f99449f4 impl) against live base
`b6cbf00bdaf5256a1fa9d919a26450d201fec7ef` (resolve-review-base.sh, origin/main).

### Phase 1: Spec Review — FAIL

Checklist:
- ACs: the Linear-style done-when and "existing connectors unchanged" are both covered: by
  `ConnectorCustomHeadersDoneWhenSpec`, by `RestRequestComposerHeadersSpec` (a no-header connector composes the same
  request), and by `ConnectorAuthShapeSpec` (read-back). Driver-brief additions are covered: validation, the credential is
  never replaced, no logging, Advanced collapsed, docs. PASS.
- Tasks all `[x]` and match the diff. PASS.
- Scope: no creep. `InlineConnectorSetup` and `ConnectorCompletionPage` are left out, with the reason given (D7). PASS.
- Regressions: source forms are unchanged. `rowError` is passed only by `ConnectorAdvancedSection`, and
  `RestApiForm.tsx:100-101` and `EditSourceSettingsRest.tsx:92,97` pass nothing. Jest 4.9 keeps the old duplicate hint. PASS.
- API contract: the helio-api-contract skill bullet and the connectors README section are additive and accurate. No
  schema or route shape change. helio-mcp is untouched, which is correct. PASS.
- **Planning artifacts reflect the final behaviour and evidence: FAIL** (Change Requests 1 and 2).
  - design.md D3 "Honest note" says "the Content-Type leg alone is not red on main; `apollo-require-preflight`, the
    validation and the UI are". The executor's own red run contradicts this. In `red-backend.txt` (lines ~1400-1626),
    all four `ConnectorCustomHeadersDoneWhenSpec` tests PASS on the red commit (succeeded 22, failed 26; the four failed
    suites are listed and DoneWhen is not one of them). This is because main already stored `defaultHeaders` without
    validation and already sent them. So the preflight GET leg is not red on main either. The whole done-when spec is a
    guard, not a red.
  - design.md D8 says the done-when uses "the real connector and source routes (... create a POST `/graphql` source
    with a JSON body, read it)". The spec creates the connector through the real `ConnectorEntityRoutes`, but it reads
    through `driver.fetch` and never goes through a source route. I judge this an acceptable proof: every read path
    (SPI `fetch`, `fetchInUnit`, paged) goes through the same `RestRequestComposer.composeRequest`
    (RestApiConnectorDriver.scala:122/225/313). But the design must describe what was actually built.
- CONSTRAINTS in workflow-state.md: `[]`. Driver constraints C1-C14 were honoured in what I could observe (lane DB, no
  env reads, red committed first). PASS.

### Phase 2: Code Review — PASS

Fresh gate runs (mine, in WORKTREE_PATH; outputs in `.concertino/scratch/HEL-1717/eval1-*.txt`):
- `npm ci` (root and frontend) OK.
- `npm run lint` exits 1 with 24 errors, all in gitignored, rendered `scripts/concertino/**/*.cjs`. This is the known
  CON-313 failure on main and not in this diff. `npx eslint --max-warnings=0` on all 13 changed ts/tsx files: exit 0.
- `npm run typecheck` 0. `npm run format:check` 0. `npm --prefix frontend run build` 0.
- `npm test`: root 135/135 suites (1384 tests), frontend 1340/1340 suites (13449 tests), exit 0.
- Hook steps run by hand: check:repo-integrity, e2e-types, schemas, spec-structure, openspec, scala-quality,
  test-temp-dir-hygiene and e2e-evidence-paths all exit 0.
- Backend (`nice -n 19 sbt -J-Xmx3g testOnly ...`, three shards, each passing hel1468-guard with failed=0 aborted=0):
  - `domain.connectors.* services.sources.*`: 126 suites, 1702 passed, 6 canceled.
  - `api.routes.sources.* domain.engine.*`: 108 suites, 2292 passed, 7 canceled.
  - `services.pipelines.* services.proposals.* services.patchsets.*`: 205 suites, 1612 passed, 2 canceled.
  - Every cancel is a pre-existing measurement test that only runs when an env var is set (`HELIO_MEASURE=1`,
    `HELIO_*_HEAP_EVIDENCE_PATH`, "(gated)"). None is in a HEL-1717 spec. The executor's "assumed pre-existing" claim
    is confirmed.
  - None of the new or changed files produces a compiler warning.
- Playwright `e2e/hel1717-connector-custom-headers.spec.ts`: 3/3 passed (2 workers, lane DATABASE_URL, servers on
  7149/10056). The teardown deleted the 3 throwaway users.

Skipped hooks (CON-185): both commits disclose `git commit -n` and the reason (CON-313 rendered-script eslint, and a
red commit) in the commit message. My own runs above cover the hook content. No undisclosed skip.

Checklist:
- Canonical code quality (CONTRIBUTING.md): no inline FQNs, imports are grouped, and every file is well under ~400
  lines. The largest touched files are ConnectorModals.headers.test.tsx 218, ConnectorEntityService.scala 195 to 204,
  and RestRequestComposer.scala 173 to 185. PASS.
- DESIGN.md [mechanical]: ConnectorAdvancedSection.css uses only `--space-*`, `--text-xs` and `--app-text-muted`. No
  literals, no inline styles. The summary uses the shared `disclosure-summary tap-expand-44` recipe (HEL-1502). Errors
  use `InlineError` and the existing `role="alert"` slot. PASS.
- Security: one validator runs on both create (ConnectorEntityService.scala:55-70) and update (:115-125) before any
  write. I verified live by PATCH against the running backend: a CR/LF value, NUL, `COOKIE`, `Host` and a numeric value
  each got a 400 naming the header and never the value, and the stored config was unchanged. Reserved names include an
  api_key connector's own header name. The credential-wins filter remains as defence in depth. Header values are not
  logged: no log line prints request headers, and the old Pekko WARN that echoed `Content-Type: application/json`
  (red-backend.txt:1610) no longer fires for a connector default, because that value is now the entity type and not a
  raw header. A grep for "Explicitly set HTTP header" over my three shards finds 0 hits. PASS.
- Error handling: a refusal writes nothing (route specs count rows before and after). D4 lenient read never collapses
  the auth shape. PASS.
- Tests meaningful: the validation, merge, Content-Type precedence, lenient-read and UI tests were red first
  (26 backend failures in red-backend.txt, plus red-jest.txt and red-e2e.txt). The done-when spec is a guard; see Phase 1
  and CR 1. The 4.5 redaction test is correctly labelled as a GUARD.
- Edit blocks Save only when the headers changed and are invalid (EditConnectorModal.tsx `headersBlocked`). Live check:
  a duplicate `content-type` row disabled Save, and a legacy-style unchanged list does not block. A rename alone sends
  no `config` (jest 4.8, e2e test 3). PASS.
- Dead code, over-engineering, type safety: none found. `as Record<string, unknown>` after an object guard is
  justified. PASS.

### Phase 3: UI Review — PASS

Fresh servers started by me via start-servers.sh with the lane DATABASE_URL. Backend PID 3895768 and vite PID 3896246
both started at 01:52, after the HEAD commit at 01:33, so these were not reused servers. My throwaway user existed in
`helio_hel1717`: the buildUserDeleteSql guard matched 1 row there. Servers were stopped with stop-servers.sh and both
ports are free. The user `8503fbe4-ba52-4692-b2b1-c9a3ebdf6e0c` and its connector were deleted by exact id. The
browser was left on about:blank with no open dialog.

- Happy path: Add connector, then Advanced, then `Content-Type: application/json`, then Create. `GET /api/connectors`
  shows `defaultHeaders: {"Content-Type":"application/json"}`. Edit then shows "Advanced - 1 request header"; adding
  `apollo-require-preflight: true` and saving stores both, with `authType` kept. PASS.
- Unhappy paths: a reserved `authorization` row gives an inline alert and Create is disabled. Duplicate `content-type`
  gives an alert on both rows and Save is disabled. A server 400 (`application/json; charset`, which the client accepts
  and the server refuses) is shown inline through InlineError. PASS (see the non-blocking notes on wording).
- Console: no JS errors. The only errors are the deliberate 400s I sent, plus a 401 from another lane's port 7617 that
  was already in the shared browser session.
- Entry points: ConnectorsPage Add and Edit. `ConnectorSelectField` reaches the same `CreateConnectorModal` (code
  verified, `ConnectorSelectField.tsx:14`).
- Keyboard and screen reader: Tab reaches the `<summary>`, which has a 2px solid accent focus outline. Enter opens it.
  Tab then reaches "Add header". Inputs are named "Request headers name/value", the row error is `role="alert"`, and
  the name input gets `aria-invalid`. PASS.
- Breakpoints: with the section open and one row, document and dialog horizontal overflow is 0 at 1440, 1100, 768 and
  390. Rows sit inside the dialog. At 390 the row stacks name, value and remove. Checked in both themes. PASS.
- Evidence:
  - `/home/matt/Development/helio/.concertino/runs/HEL-1717/evidence/.concertino/scratch/HEL-1717/eval1-add-error-light-1440.png`
    (the filename says light, but this capture is the DARK theme: the default before I switched) shows the reserved-name
    error at 1440.
  - `.../eval1-edit-server400-light-1440.png` shows light Edit with the server 400 inline.
  - `.../eval1-add-open-light-390.png` and `.../eval1-add-open-dark-390.png` show the open section at phone width.
- Subjective cohesion (summary font size, spacing under the credential note, the "Advanced - N" hyphen) is left to the
  skeptic.

### Overall: FAIL

### Change Requests

1. `backend/src/test/scala/com/helio/api/routes/sources/ConnectorCustomHeadersDoneWhenSpec.scala`, third test title
   "fail with the stub's 400 ... (the red leg)". This is not a red leg. It passed on the red commit (red-backend.txt,
   DoneWhen section) and it can only show that the stub discriminates. Rename it as a stub control, for example "...
   (control: the stub refuses a header-less GET)". In the class Scaladoc, state that the whole spec is a GUARD that is
   green on main, because main already stored and sent `defaultHeaders`. Also state that the POST Content-Type leg does
   not tell the feature apart from its absence, since the fourth test shows a header-less JSON POST also gets data.
   Point to the specs that are red: `RestRequestComposerHeadersSpec` (the D3 Content-Type precedence) and the
   validation and lenient-read specs.
2. `openspec/changes/connector-custom-request-headers/design.md`:
   - D3 "Honest note": remove the claim that the `apollo-require-preflight` leg is red on main. Say that the done-when
     spec is green on main and that the red tests for this change are validation, the D2a merge, D3 precedence,
     the D4 lenient read and the UI.
   - D8: say that the source is read through `RestApiConnectorDriver.fetch`, not through a source route. Give the reason:
     every read path goes through `RestRequestComposer.composeRequest`.
   - The PR body must carry the same honest statement.

### Non-blocking Suggestions

- `frontend/src/features/connectors/connectorHeaders.ts:12` `MEDIA_TYPE` accepts `application/json; charset`, which the
  server's `ContentType.parse` refuses. The user then sees the raw server text "defaultHeaders: header 'Content-Type'
  must be ...", including the internal key. Tighten the parameter part to `(;\s*token=(token|quoted-string))*`, or
  drop the `defaultHeaders:` prefix from user-facing messages.
- The InlineError from a previous server 400 stays visible after the user corrects the row and until the next submit.
  This is the existing modal pattern; consider clearing it on change.
- There is no route-level PATCH test for a CR/LF value. The validator is shared and unit-tested, and I verified PATCH
  CR/LF live, but a one-line PATCH leg in `ConnectorEntityRoutesHeadersSpec` would pin it.
- Every row's inputs share the accessible names "Request headers name/value", so a screen reader cannot tell rows
  apart. This was already true of `KeyValueListField` before this change and is a follow-up candidate (MINOR), not
  this PR.

Follow-up candidates (not filed): the KeyValueListField per-row accessible names (MINOR, a11y).
