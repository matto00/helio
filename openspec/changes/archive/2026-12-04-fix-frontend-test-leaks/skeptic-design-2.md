## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed HEAD e3930f349cd2ae1d24f9509ffe62a7354b6fada2. The change dir is untracked and there are no implementation commits.

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=task/frontend-test-leak-cleanup/HEL-1979`.
- I re-read ticket.md, proposal.md, design.md, tasks.md and round 1's skeptic-design-1.md. For each round-1 change request I checked the revision against the tree.
  1. **CR1 (Context names the probed cause): addressed.** design.md Context cites `DatasetSchemaEditor.tsx:84`, the reducer map in `AppFixtures.tsx`, which has no `datasetRows`, and `store/store.ts` `sliceReducers`. It classifies the cause as a setup gap and records that the old hypothesis is refuted.
     - Tree check: `AppFixtures.tsx:105-122` registers 15 reducers and none is `datasetRows` or `sourceSamples`.
     - `store/store.ts:88-89` registers both.
  2. **CR2 (D1(a) fix site and decision): addressed.** The design decides between the two options: add `datasetRows`, plus `sourceSamples` and others only if a re-probe needs them. It rejects the option of building the store from the production map, for two reasons:
     - `sliceReducers` is not exported. Tree check: `store/store.ts:67` declares `const sliceReducers` and the file's exports are lines 61, 110, 131 and 132 only, so the claim is true.
     - Every sharing file's initial state would change.
  3. **CR2 (other claims): verified.**
     - The five-file sharing list is accurate. `grep -rl AppFixtures` returns exactly App.test, App.navigation, App.shellCreate, App.phoneSheet and App.strictMode. `ShareDialogFocusRestore.test.tsx` defines its own local `renderApp` at line 102 and is unaffected.
     - The conditional service-mock step is grounded. `dataSourceServiceMock` (`AppMockFactories.tsx:81-85`) exposes only `fetchSources`. `DatasetSchemaEditor.tsx:120,202-203` dispatch `fetchDatasetSchemaThunk` and `fetchDatasetRowsPage`.
     - The design requires a re-probe and says not to add mocks unless that re-probe shows they are needed.
  4. **CR3 (assertion targets the real surface): addressed.** The assertion is now ErrorBoundary-absence. Tree check: the selectors it names exist in `ErrorBoundary.tsx`:
     - `role="alert"` and `.error-boundary` at line 53
     - "Something went wrong" at line 55
     - the "Uncaught error in view:" console call at line 39
     The optional console spy is call-through only. The `TypeError`/`at ` body-text matching is removed. The assertion must be red first (task 1.3).
  5. **CR4 (D1(b) scope): addressed.** D1(b) says the boundary's message and stack rendering is intended behaviour, not the defect. D1(b) now applies only as a contingency, for a different production-reachable render error.
  6. **CR5 (tasks match the design): addressed.**
     - Task 1.2 reproduces the missing-reducer cause.
     - Task 1.4 runs a reducer-removal mutation, plus a separate mock-removal mutation.
     - Task 1.4 notes the shared fixture is covered by task 3.1.
- **Round-1 non-blocking notes: folded in.**
  - D2 prefers removing only the leaked node, and the guard prints `body.innerHTML`.
  - D2 notes the leaking test may not be the first one.
  - proposal.md Impact names `app/test/AppFixtures.tsx`.
- **Item 2 design (D2/D3/D4): still sound.**
  - A start-of-test `beforeEach` guard does not depend on the order of the `afterEach` hooks relative to RTL's auto-cleanup, because every `afterEach` has finished before the next `beforeEach` runs.
  - The red-first and mutation proof (D3) is specified.
  - The plan to split the file if it grows past ~400 lines (D4) follows the ticket's driver constraint.
- **Placeholders, contradictions and scope:**
  - No TODO/TBD.
  - The design, proposal and tasks agree.
  - Each AC maps to a task: AC1 to tasks 1.1-1.4, AC2 to 2.1-2.3, AC3 to 2.4 and 3.1.
  - There are no API or schema changes, so no contract delta is needed (`skip_specs: true`).

### Verdict: CONFIRM

### Non-blocking notes
- Task 2.1's "expected: panelFit's safe-area probe" is still a hypothesis for the executor to confirm. The design correctly keeps it as a probe step.
- The re-probe in task 1.4 should also check the other four App test files. If adding `datasetRows` lets some other route render further than before, a different latent fixture gap could appear in them. The full jest run in task 3.1 catches failures, but logged-only errors should be read too.
