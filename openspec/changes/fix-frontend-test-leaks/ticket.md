# HEL-1979: Frontend tests: a leaked probe div in PipelineMobileLayout.test and an error stack rendered in App.test's /sources phone sheet

## Description

Two test problems that wave 3c (HEL-1967) found. Both existed before the split and are still there on main.

1. **App.test.tsx, "phone section sheet on /sources...".** The test renders a `DatasetSchemaEditor` error stack into the DOM. Find out first whether this is a real render error the test is hiding, or only a test-setup gap. A real defect gets fixed or escalated; a setup gap gets a correct fixture.
2. **PipelineMobileLayout.test.tsx.** The first test leaves a body-level probe div in the DOM, and the later tests run with it still there. Clean it up so each test starts from an empty body.

Premise note (Setup, CON-136): HEL-1968 (275e6a7b7) split App.test.tsx; the /sources test now lives in `frontend/src/app/App.phoneSheet.test.tsx` ("phone section sheet on /sources navigates to the chosen source's detail route"). `frontend/src/features/pipelines/ui/mobile/PipelineMobileLayout.test.tsx` is 397 lines. Neither file is in HEL-1969's (wave 3e) split list.

## Acceptance criteria

* Explain the App.test error stack (probe-confirmed). Afterwards the test renders without it, or the real defect is escalated.
* No body-level node leaks out of PipelineMobileLayout.test.tsx's tests.
* Every existing test title is kept, and full jest stays green.

## Driver constraints (binding)

- Test-only unless item 1 proves a real production render defect. A narrow, clearly scoped real defect may be fixed (then run the relevant phone /sources e2e specs); otherwise escalate it. Never a console/error suppressor, never a loosened assertion.
- Item 2: the "starts from an empty body" assertion must be red on current code first (recorded), and the fix is in the test's teardown, not by deleting the probe's purpose.
- Any file this change grows past ~400 lines is split in this PR, behaviour-preserving, titles kept.
