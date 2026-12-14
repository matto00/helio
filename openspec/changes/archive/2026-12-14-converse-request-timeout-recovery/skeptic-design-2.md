## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD f19c0e8d6991c2d814dd2b2889137fc1ae9bba3d. The change dir is untracked and holds planning artifacts only.

### What I verified (with evidence)

**Owner ruling.**
- D1 sets 270 s, which is under 300 s.
- `infra/deploy-backend.sh` and `.github/workflows/cd-backend.yml` contain no `timeout` flag (grep found nothing), so prod runs on Cloud Run's 300 s default. 270 s therefore really is under the platform limit.
- Nothing in tasks.md touches `infra/` or the deploy workflows. C8 forbids it.

**Round-1 CR1 (unconditional idle-timeout raise): addressed.**
- D2 and task 2.3 now set `idle-timeout = 300 s` unconditionally.
- The config test asserts idle > converse timeout and converse < 300 s.
- Task 4.1 names the revert mutation.

**Round-1 CR2 (contract): addressed.**
- D3 names the type `ConverseTimeoutResponse(code, message)` and adds the schema `schemas/assistant/converse-timeout-response.schema.json` (no such file exists today; `ls schemas/assistant`) and the fixture `shared-test-fixtures/converse-timeout/response.json`.
- The backend spec asserts body == fixture, and the jest `isCutOff` test reads the same fixture.
- There is precedent for both sides reading `shared-test-fixtures` (e.g. `frontend/src/utils/chartTimeAxis.test.ts`, `backend/.../ChartReferenceMarksSpec.scala`).
- The Playwright spec has a 503-body case. C11 binds all of this.

**Round-1 CR3 (D7 implementability): addressed.**
- The thunk now emits client codes (`CONVERSE_RECOVERY_EXPIRED`, `CONVERSE_UNREACHABLE`), and the copy for each code is specified.
- A backstop catches a literal "Network Error".
- The copy no longer suggests re-sending after a cut-off.
- I checked this against `composerErrorMessage` (MessageComposer.tsx:26-35). It already switches on `payload.code` for plain objects, so adding cases there is mechanical. The palette path (`ChatPage.tsx:90`) also routes through `composerErrorMessage`, so both send paths get the new copy.

**Round-1 CR4 (lifecycle): addressed.**
- (a) D6 guards `converse.fulfilled` with `activeConversation.data?.id === meta.arg.id`. Today it replaces the data unconditionally (slice:357-362).
- (b) D5 stops polling on an epoch change (the `getSessionEpoch` pattern, as in `startConversationWithMessage.ts:33-37`) and on a 401, 403 or 404.
- (c) `converseInFlight` is keyed by conversation id.
- D8 lists jest cases for (a), (b) and (c), and task 4.2 lists their mutations.

**Round-1 CR5 (palette path): addressed.**
- The composer's busy state is derived from slice-level `converseInFlight`. That entry is set on `converse.pending` via `meta.arg.id`, which both paths dispatch: `startConversationWithMessage` dispatches `converse` after `setSelectedConversationId`.
- There is a spec scenario and a Playwright palette case for this.

**Round-1 CR6 (test seam): addressed.**
- D1 threads `converseRequestTimeout` (default 270 s) and `corsSettings` through `ApiRoutes` -> `ApiRoutesTree` -> `AssistantConversationRoutes`. `ApiRoutesTree.scala:322` constructs `AssistantConversationRoutes`, and `ApiRoutes.scala:230` constructs the tree, so the path exists.
- D8(c) names the non-converse slow route.
- D3 states the expected headers: Allow-Origin, Allow-Credentials, Expose-Headers, and `Vary` exactly as `cors()` emits it. It also makes "same" checkable by comparing the CORS header set of a 200 converse with that of the 503.

**Round-1 non-blocking notes:** all three are now in Risks (instance scale-in, another tab overwriting the key, a retry after the window).

**Backend facts re-checked.**
- `checkConverseCap` charges atomically before the loop via `incrementIfUnderCap` (ChatAccessService.scala:40-49). It runs only on the converse route, after the replay check (AssistantConversationRoutes.scala:279-296).
- Polling with `GET /:id` never charges, so D4's single-charge claim holds.
- The frontend `httpClient` has only a 401 response interceptor (httpClient.ts:28-31), with no retry on 503 or 504. So "no second converse request" cannot be broken by a hidden retry.

**Spec deltas.**
- `ADDED` targets `assistant-live-converse` with two new requirement names that don't collide with existing ones.
- `MODIFIED` uses the exact existing header "A send error is reconciled against the server before being displayed as failure" (assistant-send-reliability/spec.md:26). It keeps both original scenarios and adds three.
- `openspec validate converse-request-timeout-recovery --strict` reports the change as valid.

**AC coverage.**

| AC | Covered by |
| --- | --- |
| AC1 (cause) | task 1.1 probe with recorded evidence |
| AC2 (no Network Error up to a few minutes) | D1, D2, D8(a) |
| AC3 (working state, auto pick-up, no duplicates) | D5, D6, D8 jest + Playwright "exactly one converse request" |
| AC4 (clear error) | D7 |
| AC5 (test longer than the old limit) | D8(a)/(b) real socket |

No scope drift: tier, limits, hop budget and web search are all explicitly unchanged (C10).

### Verdict: CONFIRM

### Non-blocking notes

1. **Red-first needs a compilable seam.**
   - Tasks 1.2 and 1.3 run red "on the unchanged code".
   - The backend spec needs the `converseRequestTimeout` parameter, and the jest tests need `converseRecovery.ts`. Neither exists yet, so on unchanged code the red would be a compile or import failure, which proves nothing.
   - Land the no-behaviour plumbing first (the parameter threaded with the 270 s default but not yet applied, and a stub module), so the committed red runs are assertion failures.
   - The evaluator should check that the red `.txt` files show assertion failures, not compile errors.
2. **Guard on `converse.fulfilled`.**
   - `activeConversation.data?.id === meta.arg.id` drops a reply when the user's *selected* conversation is `meta.arg.id` but its `selectConversation` GET has not landed yet (data null or still the previous conversation). That GET could then show the pre-turn transcript.
   - The window is tiny, because the GET takes milliseconds and the turn takes seconds. Still, consider accepting the reply when `selectedConversationId === meta.arg.id` as well, or re-fetching in that case.
3. **Offline sends wait out the whole window.**
   - A send that never reached the server (the browser is offline) is a no-response, so it is treated as a cut-off.
   - The user sees "still working" for up to 300 s before getting `CONVERSE_UNREACHABLE` or `EXPIRED`.
   - Ending early after several consecutive network-level poll failures would be kinder. It is not an AC violation.
4. **Epoch-change abandon.** D5 says "abandon silently, nothing dispatched". The thunk still has to settle, and RTK will dispatch `rejected`. State what it rejects with (e.g. a silent code that `composerErrorMessage` never surfaces), so the promise doesn't hang and no copy leaks into the next session.
5. **D8(c) route choice.** D8(c) says "or the nearest route". Any route that goes through the same slow fake transport and that the spec can reach without heavy fixtures (e.g. `POST /api/authoring/dashboard`) satisfies the intent. Just name the one used in the spec.
6. **The production constant must be referenceable.** The config test should read the production 270 s value from a named constant (the same one used as `ApiRoutes`' default), not a re-typed literal. Otherwise the "converse < 300 s and < idle" assertion can drift from what production actually uses.
