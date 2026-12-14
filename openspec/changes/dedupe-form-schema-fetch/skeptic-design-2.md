## Skeptic Report — design gate (round 2, skeptic-design-2.md)

### What I verified (with evidence)
- Spawn-cwd guard: `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=bug/dedupe-form-schema-fetch/HEL-2113`.
  Reviewed HEAD `bb901d2a1bfa4f62aeed1cec15299299f9105234`; the change dir is untracked (planning only).
- Read ticket.md, proposal.md, design.md, tasks.md and specs/form-panel-rendering/spec.md in full.
- Ground-truth checks of the design's Context claims:
  - `frontend/src/features/panels/ui/form/FormPanelView.tsx:52` sets `isFormOwner = formOwnerId != null && formOwnerId === currentUserId`.
    The single schema effect is at `:107-130`. It uses `fetchDatasetSchema` / `fetchFormSchema` and deps `[config.dataSourceId, panelId, isFormOwner, retryToken]`. This is accurate.
  - `frontend/src/main.tsx:117` wraps the app in `React.StrictMode`. This is accurate.
  - `playwright.config.ts` HEL-1691 block: when `HELIO_E2E_PROD_BUILD` is unset, the only project is `dev`. Only `@prod-build`-tagged tests
    run on `vite preview`. This is accurate.
  - `package.json:75,82` contains `check:e2e-prod-build-projects` and `e2e:prod-build`. `e2e/prod-build.guard.ts` exists.
  - `openspec/changes/archive/2026-12-12-fix-form-status-flake/design.md:60` contains "4 fetches for 2 forms", which is the HEL-2109 source.
- Round-1 change requests, each checked against the current artifacts:
  1. False premise: fixed. Context now states the dev-project partition. It names StrictMode as the leading candidate and keeps a
     production cause as a candidate only if the production count shows it.
  2. Missing "no production double" arm: fixed. D2 arm 0 defines the proof of StrictMode attribution (dev 2, prod 1 per route,
     mount/unmount/remount with no input change). In that case the work stops after task 1 (task 1.4) and escalates with explicit
     options. A late `isFormOwner` flip is correctly routed to arm 1, not arm 0.
  3. Production-build mechanism: fixed. D4 and tasks 2.1/2.2/4.1 require `@prod-build`, `npm run e2e:prod-build` and
     `check:e2e-prod-build-projects`.
  4. Count assertions: fixed. The owner variant asserts 0 `/form-schema`. The editor variant asserts 0 `/api/data-sources/*`. Counts are
     per form panel, on a fixture with two distinct sources. The same-source case is stated explicitly, and it agrees with the scenario's "at most once".
- My own adversarial pass:
  - AC coverage. "Find both call sites" maps to D1/task 1.3. "At most once, refetch only on change" maps to D3 and the spec bound.
    "Red/green count on 2+ forms" maps to D4/tasks 2-4. "Behaviour unchanged for owner/editor, counter and deleted source" maps to D3, task 4.2 and the counter form in the fixture.
  - No TODO/TBD. Arm 2's in-flight-only dedupe cannot serve stale data or a reused failure, which matches the spec's "A failed request SHALL never be reused".
    Arm 2 also escalates instead of inventing a settled cache. Under StrictMode the remount overlaps the first request, so in-flight sharing does cover it.
  - No API/schema change, so no contract delta is needed. The spec delta is a well-formed MODIFIED requirement that keeps the existing scenarios.

### Verdict: CONFIRM

### Non-blocking notes
- If the arm-0 escalation is answered `dedupe-dev-double`, the spec delta's normative sentence ("A production build SHALL ...") and the
  new scenario ("in a production build") no longer describe what is tested. Under that answer, reword them to cover any build (or the dev build)
  before implementation, and drop the `@prod-build` tag from the count spec, as D4 already says.
- `e2e/README.md:89-96` frames `@prod-build` as the latency-test mechanism. A request-count test also fits the partition
  (it measures nothing StrictMode should inflate). A one-line comment in the new spec explaining the tag would save a reviewer the question.
- tasks.md "Standing Constraints" now has C1, so the round-1 nit about the empty heading is resolved.
