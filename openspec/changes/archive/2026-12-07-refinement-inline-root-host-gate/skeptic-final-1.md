## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: ce7a80451f4aeb0a4e412bd78281ff3c12398f74 (merge of origin/main). Base resolved live with
`resolve-review-base.sh`: 6cca881e433665e269c8888f3e4681d104ee77ff. Backend only; no UI in scope (step 4 skipped).

### What I verified (with evidence)

**Where the refinement fetches happen.** `RefinementService.refine` is the only entry point (`RefinementRoutes.scala:70`).
`parseAndValidate` is the only caller of `patchSetPreviewService.preview` in refinement. The other preview callers are
`AssistantToolExecutor` (already gated) and `PatchSetRoutes`, where the user writes the request body. In the patch-set
resolvers, only `PatchSetPipelineResolvers.resolvePipelineCreate` reaches `PipelineRootDryRun.rootSchema`, which calls
`dryRunRestSchema` and `dryRunSqlSchema`. The other edits make no request:
- `dataSource` create accepts only the `dataset` kind and has no I/O.
- `pipeline` update has no root dry run.
- `pipelineStep` resolvers do not use `sourceService`.

No other refinement fetch path is left open (point 6).

**The gate selects the same roots the resolver fetches.** `InlineFetchRoots` matches on exactly `("pipeline","create")`,
which is the same tuple the resolver dispatches on (`PatchSetApplyResolvers.scala:105`). It decodes the same
`createPatch` with `createPipelineRequestFormat`, and it uses the same `DataSourceKind.canonicalize` on `type`. A root
whose `sourceId` is blank (`Some("  ")`) is treated as inline by the gate, while the resolver treats it as existing.
That makes the gate the stricter of the two, which fails closed.

**AC1 (host rule).** `RefinementPatchSetGate.check` runs before `preview`. When it returns `Some(refusal)`, the code
returns `Left` and `preview` is never called (`RefinementService.scala` parseAndValidate). This holds on both the first
attempt and the repair. The user texts are:
- turn 1: `request.message`;
- a continuation: the `displayTurns` with role `user`, plus the message. `RefinementConversationTurns` lines 56 and 84
  store the raw `userMessageText` there, and `apiHistory` is never used.

**AC2 and C15 (reuse, not copy).**
- Host decisions: `AssistantConnectionGate.restDecision` and `sqlDecision` were factored out. `checkRest` and `checkSql`
  call them and produce the same refusal string (I read the diff).
- Typed hosts: `UserTypedHosts.fromTexts`; `from` delegates to it.
- Consent: `AssistantTlsConsent.askedForInsecureIn`; `askedForInsecure` delegates to it, and `check` is reused.
- Saved hosts: the shared `SavedHostLookup` instance.

`AssistantPatchSetGate` now walks `InlineFetchRoots`. Its prefix (`propose_patch_set: edits[i].roots[j]:`), its order
and its messages are the same as before. No logic was copied.

**Unchanged assistant behaviour.** I ran `testOnly com.helio.services.assistant.*` on HEAD: `Suites: completed 25,
aborted 0` / `Tests: succeeded 298, failed 0` / `All tests passed.`

**Wiring order and null handling (point 5).**
- `savedHostLookup` is declared above `refinementServiceOpt` in `ApiRoutesServiceWiring.scala`, and both services
  receive it.
- `RefinementService` runs `require(savedHostLookup != null)` before it builds any other field.
- A lookup failure, or a lookup that throws synchronously, falls back to `SavedHosts.Empty` with a log line that carries
  the class name only. Unit tests pin both cases.
- `RefinementWiredHostGateSpec` drives `POST /api/refinements` through the real `ApiRoutes` and the real
  `RepositorySavedHostLookup`. This fresh run passed on HEAD, and its info lines show `other: 422 ... is not a host of
  the user's saved sources ...` and `saver: 200`.

**AC3 and the added-scope test.** I ran the new and refinement specs on HEAD:
`RefinementHostGateSpec RefinementWiredHostGateSpec RefinementPatchSetGateSpec RefinementServiceSpec
RefinementRoutesSpec ClaudeRoutesChatGateSpec` gave `Suites: completed 6, aborted 0` / `Tests: succeeded 52, failed 0`
/ `All tests passed.` I also ran `com.helio.services.patchsets.* com.helio.api.routes.patchsets.*`: `Suites: completed
68` / `Tests: succeeded 637, failed 0` / `All tests passed.` `npm run check:scala-quality` reported `clean` with EXIT=0
(soft warnings only).

**Point 1 (the SQL fixture is reached as `localhost`).** The diff makes no change under `services/sources`, so nothing
in production changed. `localhost` is admitted only by the test's own `isBlocked` lambda, passed through the existing
`sqlIsBlocked` seam; the production default still blocks loopback. The SQL zero-accept proof is still non-vacuous:
- The zero case and its control use the same root, fixture and seams. They differ only in whether the user typed
  `postgresql://localhost:<port>/app`, and the control asserts `sqlAccepts >= 1`.
- The refused message must contain `localhost:<port>`, so the zero comes from the host gate, not from an earlier
  validation failure.
- The insecure case uses a typed, admitted host. It is refused on `tlsMode` with 0 accepts, and its control (the word
  insecure, same root) reaches >= 1 accept.

The deviation from D7(a), which asked for a named host, was disclosed and costs no rigour.

**Point 2 (fails first, TLS).** I diffed the red commit 7c16fcc77 against 22b9bca32. The SQL tests changed only the
fixture host name (`fx.name` to `fx.sqlHost`); the assertions did not change. At red time, the "did not ask" case
failed on `result.isLeft` (insecure accepted), which is the behaviour the added-scope AC forbids. That is a genuine
first failure. The "asked" case is the positive case and cannot fail without a gate. That is inherent to the AC, and
the counters were re-proved against the final fixture by M1 and M3. The evaluator reproduced M1 independently. I did
not re-run M3. Removing the TLS branch leaves the typed `localhost` host admitted by `sqlDecision`, so the insecure root
would be previewed and connect. The test asserts `isLeft`, so it would go red.

**Point 4 (message wording).**
- The host refusal names only `HostKey.display` (host:port) or "an unrecognised host".
- The TLS refusal names no host.
- Neither says "ask the user" or `test_connection`. Both tell the reader what to do: use a saved source or remove the
  root, include the URL in the message, or say insecure.
- The format strings interpolate only `location` and `display`. The spec asserts that the path, query token and
  `test_connection` are absent.

These messages read correctly to the model as the repair prompt and to the user as the 422 in the drawer. I saw the
actual 422 body in the wired run's output.

**Gate-defect check (CON-160).** No report in this change makes an mtime-ordering claim, so there is nothing to flag.

### Verdict: CONFIRM

### Non-blocking notes
- In the drawer, the refusal refers to the reader in the third person ("the user has not typed it"). This was
  deliberate (D5 has two audiences), but it would read a little more naturally to a person as "you".
- The SQL refusal test could also assert that the message omits the database name and user (`app`/`ro`), which would
  guard against drift. The code cannot interpolate them today.
- The wired spec covers only a REST saved host. A SQL saved host through the wiring would close the symmetric case;
  the decision code is shared.
- A URL or consent typed in a turn that ended in 422 is not carried into the next turn, because only successful turns
  are persisted. This fails closed and is documented in D4.
