## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD e3930f349cd2ae1d24f9509ffe62a7354b6fada2 (no implementation commits yet).

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=task/frontend-test-leak-cleanup/HEL-1979`.
- Artifacts read: ticket.md, proposal.md, design.md, tasks.md, `.openspec.yaml` (`skip_specs: true` present, as proposal claims). No API/schema change, so no contract delta is needed.
- File-size claims hold: `App.phoneSheet.test.tsx` is 308 lines and `PipelineMobileLayout.test.tsx` is 397 lines (`wc -l`). `pipelineMobileTestKit` exists and is imported by the file.
- Item 2 claims hold statically. `shared/ui/panelFit.ts:56-68`: the module-level `safeAreaProbe` is appended to `document.body` and re-created when `!isConnected`. It is allowlisted at `shared/session/sessionModuleStateAllowlistRest.ts:321`. `readBottomInset` falls back to the probe whenever no `.bottom-nav` has a nonzero height, which is always the case in jsdom. `ActionsMenu.tsx` and `Select.tsx` import it. `installPhoneShell`/`stubDialogMethods` add no body nodes. `jest.setup.ts` has no body teardown. D2 and D3 are sound. Task 2.1 keeps the "which node" check as an executor probe, which is correct.
- **Item 1 hypothesis REFUTED by probe.** I ran `npm ci`, then `nice -n 19 npx jest --maxWorkers=1 src/app/App.phoneSheet.test.tsx -t "phone section sheet on /sources"` (exit 0, `Tests: 4 skipped, 1 passed`). Full log: `/home/matt/Development/helio/.concertino/scratch/HEL-1979/skeptic-phoneSheet.txt`. The error is:
  ```
  TypeError: Cannot read properties of undefined (reading 'bySource')
      at .../features/sources/ui/DatasetSchemaEditor.tsx:84:53
  The above error occurred in the <DatasetSchemaEditor> component.
  Uncaught error in view: TypeError: ... (shared/chrome/ErrorBoundary.tsx:39)
  ```
  `DatasetSchemaEditor.tsx:84` is `useAppSelector((s) => s.datasetRows.bySource[sourceId])`. The test store in `frontend/src/app/test/AppFixtures.tsx:105-122` (`renderApp`) registers no `datasetRows` reducer. The production `store/store.ts` registers it (line 24 import, and the reducer map from line 68 on). The fixture also omits `auditEvents`, `homeSummary`, `patchSets`, `combinedProposals`, `settings`, `shareTokens` and `sourceSamples`.

  So this is a synchronous render crash, not a rejected thunk. The App-level `ErrorBoundary` (`App.tsx:199`) catches it and renders its fallback (`role="alert"`, "Something went wrong", the message, and a `<details>` component stack). That fallback is what lands in the DOM. The ErrorBoundary rendering message and stack is deliberate, documented production behaviour (`ErrorBoundary.tsx` doc comment: "surfaced in the fallback (not just the console) so the cause is visible in production too"). The production store has the reducer, so this is a test-setup gap (D1(a) branch), but at a different site than the design names.

### Verdict: REFUTE

D1 was built on the unprobed hypothesis that the service mock is incomplete and the thunk rejects. The probe shows the real cause is the missing `datasetRows` reducer in the shared `renderApp` store. As written, D1(a) gives the executor only one prescribed fix, "extend `dataSourceServiceMock` / override in this test". That fix cannot remove the error. D1 also does not scope a change to the shared fixture that the real fix needs. An executor following the design literally would either apply an ineffective fix or deviate without a planned decision.

### Change Requests

1. **design.md Context, Item 1:** replace the UNPROBED hypothesis with the probe result above. Cite `DatasetSchemaEditor.tsx:84`, the reducer map in `app/test/AppFixtures.tsx:105-122` that lacks `datasetRows`, and `store/store.ts`, which has it. Classify the cause as a setup gap: the test store diverges from the production reducer map.
2. **design.md D1(a):** restate the fix site as `renderApp`'s store in `app/test/AppFixtures.tsx`. That fixture is shared by five files: `App.test.tsx`, `App.phoneSheet.test.tsx`, `App.navigation.test.tsx`, `App.shellCreate.test.tsx` and `App.strictMode.test.tsx`. Make an explicit decision between two options. Option one adds only `datasetRows` (plus anything else the probe shows the detail route needs, such as `sourceSamples`). Option two builds the fixture from the production reducer map so it cannot drift again. State that the full jest run covers the other four files. Keep the service-mock extension (`fetchDatasetSchema` / rows page) as a second, conditional step: once the reducer exists, `DatasetSchemaEditor` will dispatch thunks against a mock that lacks those functions, so a new rejection surface may appear. Require the executor to re-probe after the reducer fix, not assume the result.
3. **design.md D1(a) assertion:** replace "body text does not contain `TypeError`/`at `-style stack frames". The word "at" is too common to be a meaningful check. Target the actual surface: assert that no ErrorBoundary fallback renders (`queryByRole("alert")` scoped to the boundary, or the "Something went wrong" heading / `.error-boundary`), alongside the existing breadcrumb assertion. It must be red on the current fixture first, per task 1.3. Optionally also assert that `console.error` was not called with the boundary's "Uncaught error in view" message, using a spy that observes without suppressing (call-through).
4. **design.md D1(b):** state explicitly that the ErrorBoundary's rendering of message and stack is intended production behaviour, not the defect. A real backend failure cannot produce this crash, because the production store always has `datasetRows`. This stops the executor from "fixing" the boundary under the narrow-defect branch. D1(b) can stay as a contingency, but it should no longer be the open question.
5. **tasks.md 1.2/1.4:** update to match. 1.2 confirms the missing-reducer cause, as reproduced above. 1.4's mutation removes the added reducer (and separately any added mock function) and shows the new assertion goes red. Add a note that the fixture change touches four other App test files, covered by task 3.1's full jest run.

### Non-blocking notes

- D2: the blanket `afterEach` body removal is acceptable with the D3 mutation proof. Prefer removing only the leaked node(s) found in 2.1, or at least make the guard's failure message print `document.body.innerHTML` so a later red is diagnosable.
- Task 2.1's "first test" claim is still unverified. `ActionsMenu` reaches the probe through `readBottomInset`, so the leaking test may be whichever test opens a menu or popover, not literally the first. The guard-in-beforeEach design handles any order.
- proposal.md Impact already lists `app/test/` mock factories. After revision 2 it should name `app/test/AppFixtures.tsx` specifically.
