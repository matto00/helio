## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `baed9bc83ca82e6d765aa2eeccc3e4b8a76256fc` against the live base `b6cbf00bdaf5256a1fa9d919a26450d201fec7ef`
(resolve-review-base.sh, exit 0). Spawn-cwd guard: `READY`.

### What I verified (with evidence)

**Gates, re-run fresh by me (scratch: `.concertino/scratch/HEL-1717/skeptic-*.txt`)**
- `npm ci` (exit 0), then jest on `src/features/connectors` + `KeyValueListField`, 3 workers: 13 suites, 99 tests passed, exit 0.
- eslint `--max-warnings 0` on every changed frontend/e2e file: exit 0. `npm run typecheck`: exit 0.
- `nice -n 19 sbt -J-Xmx3g testOnly` on the 6 new/changed specs plus `RestApiConnectorDriverBodySpec`: 7 suites, 62 tests,
  0 failed, "All tests passed".
- File length: no changed file is past 400 lines (largest: `ConnectorModals.headers.test.tsx` 256;
  `EditConnectorModal.tsx` 127 -> 157; `CreateConnectorModal.tsx` 143 -> 164).
- Red evidence is raw runner output: `red-backend.txt` and `red-e2e.txt` contain ANSI escape sequences and sbt/Playwright
  banners; `red-backend.txt` shows `*** FAILED ***` on the validator/read-back cases; `red2-backend.txt` "succeeded 22,
  failed 2"; `red2-jest.txt` "3 failed, 93 passed". (`red-jest.txt` is partly a TS compile failure: weak, but 9 tests failed.)

**AC 1 (done-when: Linear-style POST /graphql with Content-Type under Advanced returns data)**
- `ConnectorCustomHeadersDoneWhenSpec` creates the connector through the real `ConnectorEntityRoutes` and reads a POST
  `/graphql` source via `RestApiConnectorDriver.fetch` against an in-process stub; it passed in my run.
- The chain UI -> stored config is proved separately. In the running app I created a connector in the Add modal with
  `Content-Type: application/json` under Advanced. `GET /api/connectors` returned
  `config.defaultHeaders = {"Content-Type":"application/json"}`.
- Judgment on the framing. The spec is a guard that is green on main, and the POST leg cannot tell the feature apart
  from its absence: a JSON body already went out as `application/json`. The PR states this in design D3/D8 and in the
  spec Scaladoc. What is new and red-proved: validation, the D2a merge, D3 precedence (a non-JSON default Content-Type
  becomes the entity type, `RestRequestComposerHeadersSpec`), the D4 lenient read, and the UI.
- With no localhost egress seam in the running app, the remaining honest step is the owner's real-Linear check, which
  the PR leaves to the owner. That framing is enough. Nothing more can be proved without a real third-party credential.

**AC 2 (existing connectors with no extra headers behave the same)**
- Read `RestRequestComposer.scala:52-78`. With `defaultHeaders` empty, `connectorDefaults` is empty and `connectorCtType`
  is `None`, so `entityContentType == parsedCt`. `mergedHeaders == Map.empty ++ resolvedHeaders`, the same as the old
  `Map.empty ++ resolvedHeaders`, and the credential filter is unchanged.
- Spec "compose a request with no connector headers exactly as the source describes it", plus the done-when legacy test
  (no `defaultHeaders` key, POST still reads), both passed.

**Security**
- Live probes against the running app (lane DB, throwaway user):
  - CR/LF value: `400 "Header 'X-A' has a value with a line break or NUL character"`.
  - `HOST`: `400` reserved.
  - The connector's own api_key header name in a different case (`x-api-key` vs `X-Api-Key`): `400`.
  - An array as `defaultHeaders`: `400`.
  - A value with a token plus `\n`: `400`, and the message does not echo the value.
  - None of the refusals wrote a row: after the probes the list was only `p1` and `Linear stub`.
- Credential precedence: `ConnectorHeaders.reservedReason` refuses Authorization, Proxy-Authorization and Cookie, plus the
  api_key header name. The composer's auth-name filter (`RestRequestComposer.scala:71-74`) is still in place as defence in
  depth, and spec "let the credential win over a legacy stored Authorization default" passed.
- Logging: `git grep` of log calls in RestRequestIssuer, RestApiConnectorDriver, ConnectorEntityService and
  ConnectorEntityRoutes finds no header values logged. `ConnectionTestCustomHeaderRedactionSpec` (guard) passed.

**UI (running app on 7149, lane DB `helio_hel1717`, both themes, 1280 and 390 px, keyboard)**
- Advanced is collapsed by default and opens with Enter from the focused summary. The summary uses `disclosure-summary
  tap-expand-44`, and the stored headers show in Edit.
- At 390 px the dialog and document have no horizontal overflow (0/0), and rows stack cleanly.
- Console: no errors from the UI flow; the only errors were from my own deliberate 400 probes.
- Screenshots (persisted):
  - Add modal, collapsed, dark theme (the filename says "light" by mistake):
    `/home/matt/Development/helio/.concertino/runs/HEL-1717/evidence/.concertino/scratch/HEL-1717/skeptic-add-collapsed-light.png`
  - Add modal, open, reserved-name error, dark:
    `/home/matt/Development/helio/.concertino/runs/HEL-1717/evidence/.concertino/scratch/HEL-1717/skeptic-add-open-error-dark.png`
  - Edit modal, collapsed, light:
    `/home/matt/Development/helio/.concertino/runs/HEL-1717/evidence/.concertino/scratch/HEL-1717/skeptic-edit-collapsed-light.png`
  - Edit modal, open, duplicate error, light:
    `/home/matt/Development/helio/.concertino/runs/HEL-1717/evidence/.concertino/scratch/HEL-1717/skeptic-edit-open-dup-light.png`
  - Edit modal, 390 px, light:
    `/home/matt/Development/helio/.concertino/runs/HEL-1717/evidence/.concertino/scratch/HEL-1717/skeptic-edit-390-light.png`

### Verdict: REFUTE

The backend, the security handling and the AC tracing are sound. Two visual-cohesion defects in the new UI would be
rejected by an experienced eye. Both are narrow, and neither changes behaviour.

### Change Requests

1. **The "Advanced" summary is the same size as the dialog title, so it outranks every field label.**
   - Measured: the summary's computed `font-size` is 16px (weight 500). The dialog heading "Add connector" is 16px
     (weight 600), and every field label ("Name", "Base URL", "Authentication", "Request headers") is 12px
     (`--text-xs`, `FormField.css:12`). See both "collapsed" screenshots.
   - `ConnectorAdvancedSection.css` sets no font size, so the summary inherits the body's 16px.
   - The recipe's own header (`shared/ui/disclosureSummary.css:5-6`) says "a feature adds its own block class only for
     layout-specific rules such as font size". Every sibling does: `UsageCard.css:46-47` (`--text-xs`),
     `PipelineDetailPage.stepConfigsMore.css:258-259` (`--text-xs`), `OutputEditorSheet.css:364-365` (`--text-sm`).
   - Fix: add a rule in `frontend/src/features/connectors/ui/ConnectorAdvancedSection.css`, for example
     `.connector-advanced > summary { font-size: var(--text-sm); }`. Use `--text-xs` if it should match the field labels.
     The point is that a secondary control, collapsed by default, must sit below the dialog title in the type hierarchy.
   - Add a computed-style assertion to the hel1717 Playwright spec: the summary's font size is less than the heading's.

2. **A refusal that blocks submit is shown in the warning colour while its input is outlined in the error colour.**
   - With `rowError` given, `KeyValueListField.tsx:64-69` renders the message in `.key-value-list-field__duplicate`, which
     is `color: var(--app-warning)` (`KeyValueListField.css:21-24`). That class was built for the source form's
     non-blocking "only the last value is used" hint.
   - The same row's name input has `aria-invalid="true"`, so it is drawn in `--app-error`, and Save/Create is disabled.
   - Measured:
     - Dark: message `rgb(245,185,68)` (warning), border `rgb(241,123,103)` (error).
     - Light: message `#85551a` (`--app-warning`), border `#af3325` (`--app-error`).
     - See `skeptic-add-open-error-dark.png`, `skeptic-edit-open-dup-light.png` and `skeptic-edit-390-light.png`.
   - The canonical field error is `--app-error` (`FormField.css` `.ui-form-field__error`), and DESIGN.md section 7 says
     errors are "intent-error styled".
   - Fix: when `rowError` is supplied, render its message with an error-intent class, for example a new
     `.key-value-list-field__error { grid-column: 1 / -1; font-size: var(--text-xs); color: var(--app-error); }`. Keep
     `__duplicate` (warning) for the source forms' unchanged built-in hint.
   - In the same edit, give the message a stable id and point the name input's `aria-describedby` at it. Today
     `aria-describedby` is null, so a screen-reader user who tabs back to an invalid row hears "invalid" but not why.
     `FormField`'s `errorId` pattern is the model.
   - Extend `KeyValueListField.test.tsx` and `ConnectorAdvancedSection.test.tsx`: a `rowError` message has the error
     class and is referenced by the name input's `aria-describedby`; with no `rowError`, the duplicate hint keeps the
     warning class.

### Non-blocking notes

- The summary reads "Advanced - 1 request header", with a spaced hyphen-minus. The modal subtitle on the same screen uses
  an em dash. Consider "Advanced · 1 request header" or "Advanced (1 request header)".
- The client `MEDIA_TYPE` regex and the server's `ContentType.parse` can disagree on edge cases. The server is the
  authority and its 400 is shown inline (`application/json; charset=utf-8` is accepted live).
- Every header row's inputs share the accessible names "Request headers name" and "Request headers value". This
  predates the change (it comes from `KeyValueListField`).

### Follow-up candidates (not filed)

- MINOR: per-row accessible names in `KeyValueListField` ("Request headers name, row 2"). This predates the change and
  also affects the source forms.

### Housekeeping

- I registered the throwaway user `dcfec444-6974-4c9e-b733-919c4391892b` on the lane DB `helio_hel1717` and deleted it by
  exact id with `buildUserDeleteSql`. After the delete, the users and connectors counts for that id were both 0.
- I stopped the servers with `stop-servers.sh` (`STOPPED ports=7149,10056`).
