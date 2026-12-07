## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: c32ffd89487812a3e50cd99e3700b946b65ac39d (base 7f47823eb, resolved live via resolve-review-base.sh).
Diff: 3 commits (7c16fcc77 red run, 22b9bca32 gate, c32ffd894 evidence). Backend only.

### Phase 1: Spec Review — PASS
Issues: none.

- AC1 (host rule): met. `RefinementPatchSetGate.check` runs in `RefinementService.parseAndValidate` before
  `patchSetPreviewService.preview`. A refusal never reaches the dry run. It covers inline `rest_api` and `sql`
  pipeline-create roots (`InlineFetchRoots`). User text is `displayTurns` with role `user` plus `request.message`. It is
  never `apiHistory`, which matches design D4. I confirmed that `RefinementConversationTurns` stores the raw
  `request.message` as the `"user"` display turn.
- AC2 (reuse, not copy): met. Host matching calls `AssistantConnectionGate.restDecision/sqlDecision`. These were
  factored out of `checkRest/checkSql`, and the assistant messages are unchanged byte-for-byte. Typed hosts use
  `UserTypedHosts.fromTexts`, and `from` now delegates to it. Saved hosts use the injected `SavedHostLookup`. The root
  walk is the shared `InlineFetchRoots`, used by both gates. No logic was copied.
- AC3 (deterministic test, no request, red without the gate): met and re-verified by me (see Phase 2).
- Added scope (tlsMode consent): met. The gate calls `AssistantTlsConsent.check` and the new
  `askedForInsecureIn(texts)` entry point, which `askedForInsecure` delegates to. The consent Forms and negation list
  are untouched. `RefusalMessage` is not reused, as D5 requires. Tests cover both cases: the user did not ask
  (0 accepts) and the user asked (>= 1 accept).
- Tasks 1.1–4.3 are all checked off and match the code. The spec delta (`specs/conversational-refinement/spec.md`)
  matches the implemented behaviour.
- No scope creep: the prompt change in `RefinementEditShape` is the one line D6 calls for. There is no route, schema
  or frontend change.
- CONSTRAINTS C1–C17: C15 is honoured (see AC2). C16: none of the HEL-2003 or HEL-2001 files are touched. C17: no file
  created or grown past ~400 lines; the largest touched file is `ApiRoutesServiceWiring.scala` at 323 lines. C12: see
  the note under Phase 2. C5: the executor self-reported a deviation (shell pipes on its sbt runs, output filtering
  only). It is noted here and was not repeated in this evaluation.

### Phase 2: Code Review — PASS
Issues: none blocking.

Gates I ran myself in WORKTREE_PATH. Every sbt run started with `nice -n 19 sbt -J-Xmx3g`, used the lane DATABASE_URL,
and had no pipes or redirects:
- New and refinement specs: `RefinementHostGateSpec`, `RefinementWiredHostGateSpec`, `RefinementPatchSetGateSpec`,
  `RefinementServiceSpec`, `RefinementEditShapeSpec`. 5 suites, 53 tests, all passed.
- `com.helio.services.assistant.*` (covers the refactored connection gate, patch-set gate, TLS consent and typed
  hosts). 25 suites, 298 tests, all passed.
- `com.helio.services.patchsets.*`, `com.helio.api.routes.patchsets.*`, `ClaudeRoutesChatGateSpec`,
  `DashboardAuthoringServiceConversationSpec` and `AuthoringConversationRepositorySpec`. 71 suites, 676 tests, all
  passed.
- `npm run check:scala-quality`: clean (exit 0). Its only output is soft size warnings on files that were already over
  budget.
- `prettier --check` on the change's markdown files: clean.
- Full `sbt testFull` was not run, as briefed. The affected packages were sharded as above.

Independent gate-removal mutation, done by me. It ran in a throwaway detached worktree under
`.concertino/scratch/HEL-2007/eval-mut-c1` at c32ffd894. That worktree has been removed and the delivery worktree was
never edited. The mutation made `RefinementPatchSetGate.check` always return `None` (admit everything). Result:
- `RefinementHostGateSpec`: 8 of 8 tests failed.
  - "accept a repaired patch set that drops the refused root" failed with `1 was not equal to 0`. This is a network
    counter going red, which shows the fixture really receives the request when nothing gates it.
- `RefinementWiredHostGateSpec`: 1 of 1 failed (`200 was not equal to 422`).
- The named cases that went red include the injected REST host, the injected SQL host and insecure without consent.
- This matches the executor's M1 record in `mutation-runs.txt`.

Are the "0 requests" proofs non-vacuous? Yes.
- REST uses the NAMED host `refine-fixture.test`. Only the test's `resolveHost`/`isBlocked` seams admit it (driver
  instance seam and `SourceService.sqlResolveHost/sqlIsBlocked`); the production defaults are untouched.
- Every zero-count case is paired with a control that uses the same fixture, config and seams. The control differs
  only in what admits the host (typed URL, saved host, or consent) and asserts >= 1 request or accept.
- The wired spec admits the host through `ApiRoutes`' positional `RestApiConnectorDriver` and its `dataSourceUrl*`
  and `sqlUrl*` seams. Its saved host comes from the real `RepositorySavedHostLookup` over an inserted `data_sources`
  row. So it proves the production wiring (D3), not an injected lookup.
- The executor's M5 (wire `Empty`) and M6 (old declaration order) records are consistent with the code:
  `RefinementService` calls `require(savedHostLookup != null)`, and the wiring declares the lookup above
  `refinementServiceOpt`.

Refusal messages: they read correctly to both the model (repair prompt) and the user (the 422 shown in the drawer).
They name only `host:port` (`HostKey.display`) or "an unrecognised host", and never tell anyone to ask the user or to
call test_connection. The TLS message names no host. They contain no path, query, header, body, credential or
database:
- the spec asserts the absence of the path `/secret/path`, the query token and `test_connection`;
- the unit spec asserts the absence of the query token and path fragment;
- I checked the code: the format strings interpolate only `location` and `display`.

The lookup-failure log line carries the exception class name only.

C12 note (honest disclosure, not a defect): `red-run.txt` states that the SQL cases in the committed red run failed
on `isLeft` before their counters were meaningful, because the fixture was corrected afterwards. The executor
re-proved them through M1 against the final fixture, and I independently reproduced M1.

### Phase 3: UI Review — N/A
No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` change. The spec delta is under
`openspec/changes/`. No dev servers were started.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- The SQL cases reach the fixture as `localhost`, not a named test host. This is a disclosed deviation from D7(a):
  the SQL drivers resolve hosts themselves. The paired controls make the zero non-vacuous anyway. A future SQL
  resolver seam would let the SQL cases use a named host too.
- The SQL refusal test in `RefinementHostGateSpec` could also assert that the message omits the database name and
  user (`app`/`ro`), mirroring the REST case's path and query assertions. The code cannot interpolate them today; the
  assertion would only guard against future drift.
- `RefinementWiredHostGateSpec` covers only a REST saved host. A SQL saved-host case through the wiring would close
  the last symmetric gap. This is optional, because the decision code is shared.
