## Why

Two frontend jest tests run in a polluted state: the /sources phone section sheet test in `App.phoneSheet.test.tsx` renders a `DatasetSchemaEditor` error stack into the DOM while still passing, and the first `PipelineMobileLayout.test.tsx` test leaves a body-level probe `div` that every later test in the file inherits. A passing test that renders an error stack can hide a real defect, and leaked DOM makes later tests order-dependent.

## What Changes

- The `DatasetSchemaEditor` error stack in the /sources phone sheet test is a test-setup gap (probe at the design gate): the shared `renderApp` test store has no `datasetRows` reducer, so the editor crashes on render and the App ErrorBoundary prints its fallback. Give that store the reducer (and only what a re-probe shows is also needed), and assert no ErrorBoundary fallback renders. A different, real production render error surfaced by the re-probe is fixed only when narrow, otherwise escalated.
- Add a guard to `PipelineMobileLayout.test.tsx` that fails when a body-level node leaks out of a test, then fix the leak in the test file's teardown.
- No behaviour change to the product (unless item 1 proves a narrow real defect, which would then be stated here and in design.md before it is fixed).

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. Test-only change; `skip_specs: true` is set in `.openspec.yaml`.

## Impact

- `frontend/src/app/App.phoneSheet.test.tsx` (new assertion) and `frontend/src/app/test/AppFixtures.tsx` (`renderApp`'s store gains the `datasetRows` reducer it lacks versus `store/store.ts`; shared by five App test files), plus `app/test/AppMockFactories.tsx` only if the post-fix re-probe requires it.
- `frontend/src/features/pipelines/ui/mobile/PipelineMobileLayout.test.tsx` (397 lines; may need a behaviour-preserving split if it grows past ~400).
- No backend, schema, or e2e change expected.
