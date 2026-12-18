## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `e493260a702d17de53b6866439f58963a0c4a168` against the live base `1a3b2c4459c97b7194f62723ac355a70f4694ac4` (resolve-review-base.sh; origin/main has not moved past the branch point). The worktree was clean throughout, and HEAD did not change during the review.

### Fresh gate runs (evaluator's own, cycle 1)

| Gate | Result |
| --- | --- |
| `npm run lint` | exit 1. Exactly 24 errors, all in the gitignored `scripts/concertino/**/*.cjs` (9 files, CON-313). There are none in the diff. |
| `npm run format:check` | pass |
| `npm run typecheck`, `check:helio-mcp-types`, `check:e2e-types` | pass |
| `npm test` (root jest, then frontend jest, 3 workers, lane DB exported) | root 136 suites / 1391 tests pass (incl. `helio-mcp/src/tools/bigQuerySource.test.ts` and `server.test.ts`); frontend 1341 suites / 13462 tests pass |
| `npm --prefix frontend run build` | pass |
| Hook `check:*` steps (repo-integrity, schemas, spec-structure, openspec, openspec-version, ci-complete-needs, dependabot, cloud-run-cpu, scala-quality, test-temp-dir-hygiene, e2e-evidence-paths, e2e-user-cleanup, e2e-guard-boot-wait, no-credential-leak, eslint-ts-rules, api-url-guard, tokens, migration-versions, jest-shards) | all exit 0 |
| Backend `sbt testOnly`, full suite in 6 shards (`nice -n 19 sbt -J-Xmx3g`, lane DB exported) | domain engine+steps 125/2754; domain rest + services 518/5614; infrastructure + eval/logging/spark/testkit/testsupport 177/1469; api routes pipelines 116/1173; api dashboards/panels/proposals/patchsets 103/862; api rest 183/1855. **1222 suites, 13727 tests, 0 failed, 0 aborted.** The set of suite names is identical to the executor's three shards (diffed). The domain-rest + services shard took 757 s, which is over the 600 s shard target. It finished and is reported as is. |
| e2e (`DEV_PORT=5959 BACKEND_PORT=8866`, lane DB, 2 workers) | `hel527-bigquery-source`, `hel2181-add-source-brand-tiles`: 4/4 pass. `hel2034-add-source-spacing.{desktop,phone}`: 6/6 pass |

Logs are in `/home/matt/Development/helio/.concertino/scratch/HEL-527/eval/`.

### Phase 1: Spec Review — FAIL

All ticket ACs are addressed:
- Create reads rows and builds a typed, nullable schema (BigQuerySourceServiceSpec, driver spec "read rows and infer a typed schema with nullability").
- DDL/DML is refused before execution, and only `cloud-platform.read-only` is requested. I checked the scope against the discovery excerpt in `.concertino/runs/HEL-527/evidence/bigquery-discovery-excerpt.json`: jobsQuery, getQueryResults, tablesGet and tabledataList each list exactly `bigquery`, `cloud-platform` and `cloud-platform.read-only`.
- No key is returned in any response, and an auth failure gives the envelope (C106 test through `setHttpTransportFactory` with a stubbed 400 `invalid_grant`).
- ScalaTest uses the override hooks, and `parseKind` round-trips.
- The HEL-555 carry-over (cap plus truncation) is implemented with pageToken paging.

The out-of-scope note's form and MCP tool are both present. The BigQuery source runs in a pipeline through `EngineSourceLoadOps` (`fetchInUnit` inside `withRowCap` with the rows claim) and through `/sample`. Both are exercised in BigQuerySourceServiceSpec. Every engine construction site was checked (`git grep "new InProcessPipelineEngine"`): PipelineRunService and SourceSampleService get the driver, and the draft-preview engine stays without it, as designed. All tasks are marked done. Constraints C101–C106 are honoured:
- C101: dry run first, refusal above 1 GiB, `maximumBytesBilled: "1073741824"`.
- C102: classpath before/after are byte-identical (`cmp`), with 255 entries and oauth2-http 1.27.0 already present.
- C103: no echo found in responses, MCP or errors. google-auth failures are logged by class name and status only.
- C104: no defaulted repository field; the delete is built from the public `ConnectorCredentialTable`.
- C105: `blocking { ... }`.
- C106: runtime RSA keys and the transport stub.

Every `data_sources` delete path removes the key in the same transaction. I enumerated them with git grep:
- `DataSourceWriteOps.delete` (l.82-88)
- `WorkspaceTeardownRepository.planAndExecute` (l.168-174)
- the user cascade (V92)
- V119, a historical one-shot migration

Issues:
1. The planning and doc artifacts do not match the implementation:
   - design.md D7 says the driver is built "in `app/Main.scala` next to the REST driver (l.222)". It is built in `ApiRoutesPipelineWiring.scala:94-96`.
   - `DataSourceWriteOps.scala:94-95` claims "Every path that removes a source goes through [[delete]]". That is false since this PR found and patched `WorkspaceTeardownRepository`, a second path.
   - The connectors README "Where auth lives" bullet (README.md:55-56) names only `DataSourceWriteOps.delete` as the delete site.
   A future reader who trusts any of these would miss the teardown path.

### Phase 2: Code Review — FAIL

Hook bypass (CON-185): all four commits were made with `-n`, and each commit message says so. The reason given (CON-313 only) checks out: my fresh lint shows only the 24 rendered-script errors, and every other hook step passes. One inaccuracy: `files-modified.md` says "the first two" commits were `-n`. All four were (non-blocking; fix the handoff).

Red-first: `3e53c1219` commits the specs and the red run before any implementation. The red run is a compile failure (the API does not exist yet). Behavioural red comes from the five mutation runs: statementType, maximumBytesBilled, token_uri, the source-delete credential and the teardown credential. Each names its failing spec.

File size: every new file is ≤ 256 lines. The grown files are `dataSource.ts` at 399, `sourcesSlice.ts` at 331 and `useAddSourceModalHandlers.ts` at 351, all under 400.

Issues:
1. **DESIGN.md §6 shared components [mechanical]: the read-mode toggle is hand-rolled.** In `frontend/src/features/sources/ui/forms/BigQueryForm.tsx:128-146`, "A table" / "A query" is a hand-rolled, text-only single choice: two plain `<button>`s in a `role="group"`, with the selected one marked only by a CSS class. DESIGN.md §6: "`SegmentedRadioGroup` stays the one text-only choice … Use these; do not hand-roll equivalents. **[mechanical]**". The running app shows the effect. On 5959 the accessibility snapshot exposes neither button as pressed or checked, so a screen-reader user cannot tell which mode is active. SqlTab's dialect toggle has the same pattern, but that predates this PR and is not new code.
2. **Untyped escape hatch: `inserted.asInstanceOf[BigQuerySource]` (`backend/src/main/scala/com/helio/services/sources/SourceBigQueryOps.scala:46`).** The cast has no justification and is not needed. `insertWithCredential` (`DataSourceWriteOps.scala:109-111`) widens the source it builds to `DataSource`, and the caller casts it back.

### Phase 3: UI Review — PASS (with non-blocking findings)

Checked against the running app on 5959/8866 (fresh servers started by start-servers.sh with the lane DB; PIDs 1080576 and 1080828, in this worktree). A throwaway user was used and then deleted by exact id.
- Happy path up to the read: the BigQuery tile (warehouse icon, "Google BigQuery") opens the form. Project, key (textarea plus `.json` file), read mode, dataset/table or query, and location all render. "Create source" stays disabled until a schema is inferred. A live read cannot be shown from the UI: there is no Google project (HEL-2200). That limit is stated in the e2e spec, and the in-process ScalaTest covers the read.
- Unhappy paths:
  - DML query → inline alert "BigQuery sources are read-only: …".
  - Malformed key on Infer → inline alert "The service-account key is not a valid Google service-account JSON key". The pasted `EVALSECRET` marker is not echoed.
  - Test connection on the same request shows the shared affordance's generic "The connection test could not run. Try again." (see suggestions).
  - Console errors: only the browser's network log of the deliberate 400 responses. No uncaught exceptions.
- Both themes: light and dark render with tokens. Evidence:
  - `/home/matt/Development/helio/.concertino/runs/HEL-527/evidence/.concertino/scratch/HEL-527/eval/bq-form-dark-1440.png`
  - `/home/matt/Development/helio/.concertino/runs/HEL-527/evidence/.concertino/scratch/HEL-527/eval/bq-form-light-1440.png`
- Breakpoints:
  - 1440: no overflow.
  - 1100: no overflow (dialog scrollWidth equals clientWidth, and nothing extends past the form box).
  - 768: no overflow in the dialog. The document is 3 px wider than the viewport behind the modal; this is not from the form.
  - 390: the actions row wraps correctly. Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-527/evidence/.concertino/scratch/HEL-527/eval/bq-form-light-390.png`.
- Keyboard: every control is a native button or input and is Tab-reachable. Accessible names are present. The selected-state gap is recorded under Phase 2 issue 1.

### Overall: FAIL

### Change Requests
1. `frontend/src/features/sources/ui/forms/BigQueryForm.tsx:128-146`: replace the hand-rolled toggle with `SegmentedRadioGroup` from `shared/ui`:
   `<SegmentedRadioGroup label="BigQuery read mode" options={[{ value: "table", label: "A table" }, { value: "query", label: "A query" }]} value={mode} onChange={setMode} />`
   Then update `BigQueryForm.test.tsx` and `e2e/hel527-bigquery-source.spec.ts` to use `getByRole("radio", { name: "A query" })`, and assert that exactly one option is checked.
2. `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceWriteOps.scala:109-111` and `backend/src/main/scala/com/helio/services/sources/SourceBigQueryOps.scala:46`: make `insertWithCredential` generic, `def insertWithCredential[S <: DataSource](...)(build: ConnectorCredentialId => S): Future[S]`, and drop the `asInstanceOf` (use `inserted.config` directly).
3. Make the docs match the code:
   - Fix the scaladoc at `DataSourceWriteOps.scala:94-95` so it names both delete sites (this method and `WorkspaceTeardownRepository`'s tagged teardown) plus the V92 user cascade.
   - Add `WorkspaceTeardownRepository` to the BigQuery bullet in `backend/src/main/scala/com/helio/domain/connectors/README.md:55-56`.
   - Update design.md D7 to say the driver is built in `ApiRoutesPipelineWiring` (`private[api] val bigQuery`), not `app/Main.scala`.
   - Correct `files-modified.md` to say all four commits used `-n`.

### Non-blocking Suggestions
- Test connection on a request the server refuses with a 400 (malformed key, bad project id) shows "The connection test could not run. Try again." (`connectionTestErrorText` treats any thrown request as "could not run"), while Infer shows the precise reason. This is shared with SQL. Follow-up candidate (MINOR): surface a 400's `error` text in `TestConnectionAffordance`.
- When the Test-connection error appears at 1440, "Infer schema" and "Create source" wrap their labels inside their 32 px buttons (scrollHeight 33 > clientHeight 30). SqlTab behaves the same way (it was copied from there), so this is not a regression. Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-527/evidence/.concertino/scratch/HEL-527/eval/bq-form-dark-1440.png` and `.../sql-form-dark-1440-actions.png`. Follow-up candidate (MINOR).
- `BigQueryForm.css` copies `SqlTab.css`'s actions-group and 430 px wrap rules. A shared class would keep the two from drifting.
- `BigQueryForm.tsx:114-120`: the raw `<input type="file">` renders a native grey "Choose File" in both themes. `shared/ui/FileField` exists for this, and DESIGN.md §6 recommends `FormField` for new forms' field rows.
- `BigQueryReader.scala:64`: a dry run without `totalBytesProcessed` counts as 0 bytes, so the estimate check fails open. `maximumBytesBilled` still bounds the cost. Consider refusing when the estimate is absent, to match the fail-closed `statementType` check.
- `createBigQuerySource` (sourcesSlice) drops the create response's `fetchError`, like `createSqlSource`. A create whose first read failed toasts plain success. The risk is low because Infer must succeed first.
- The mutation evidence files (`evidence/mutation-1..5.txt`) contain only runner output. Prepending the one-line diff of what was mutated would make each file self-authenticating instead of relying on tasks.md 7.5's ordering.
- `helio-mcp/src/tools/bigQuerySource.ts` declares the input shape twice (the `inputSchema` object and `createBigQueryDataSourceSchema`). Derive one from the other.
