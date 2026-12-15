## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed at HEAD 39bde88abfce598b4b828381e66648ff4ad4f89c, diff base 0811455eec6bc7e25e82595a864ad420a20a322c (resolved live;
origin/main has no newer commits). AC1 and AC3 are waived by the owner and were not judged.

### Phase 1: Spec Review — PASS
Issues: none.
- Evaluation-1's change request is addressed: an id-less dashboard no longer enters the list, and the app stays mounted.
- design.md D3 now matches the code. D4 gained the two callers evaluation-1 named.
- The red run (3b7b9d1c5) precedes the fix (ae8d4aae3): 11 failures, 6 of them the reported TypeError.
- No wording claims the original bug was found or fixed. The PR body (constraint C2) does not exist yet.

### Phase 2: Code Review — PASS
Gates, run by me, all exit 0: lint, typecheck, format:check, frontend build, `npm test` (134 suites / 1377 tests and 1240
suites / 12671 tests), both guard scripts, `openspec validate --strict`, check:openspec, check:spec-structure. No backend change.

Mutations of the new guards, each reverted (`git status` clean afterwards):

| Mutation | Result |
| --- | --- |
| `upsertDashboardById` guard removed | 9 tests fail |
| List filter removed from `fetchDashboards.fulfilled` | 2 fail |
| List filter drops only `undefined` | 2 fail |
| `getMostRecentDashboardId` normaliser removed (no test caught this in cycle 1) | 1 fails |
| `reportIdLess` removed from create / duplicate / import / proposal / fetch | 1 fails each |

Issues: none.

### Phase 3: UI Review — PASS
Private Chromium on port 7567, real backend, the id removed from the real response. Script:
`.concertino/runs/HEL-2135/evidence/eval2-idless-app-check.cjs.txt`.

| Id-less response | Result | Console error |
| --- | --- | --- |
| Create, 1440 and 390 | "No dashboard open", no extra row | yes |
| Duplicate, 1440 and 390 | "No dashboard open", no extra row | yes |
| List with the id-less item first, 1440 and 390 | rail intact, item dropped, "No dashboard open" | yes |
| List with the id-less item last, 1440 | item dropped, the real dashboard opens | yes |
| Import, 1440 | "No dashboard open" | yes |
| Dashboard proposal apply, 1440 | "No dashboard open" | yes |
| Combined proposal apply, 1440 | "No dashboard open" | no |
| First-run template, 1440 | `/dashboards/undefined` shows "Dashboard not found" | no |

No case crashed, kept a skeleton, or sent a request with an `undefined` or `null` id.

`dashboardUpserted` callers, which bypass the logging thunks:
- Combined proposal and first-run template: handled state, tested above.
- First-run CSV build (`useFirstRunBuild.ts`): same landing code as the template hook. Read, not run.
- Layout-conflict re-sync (`dashboardsSlice.ts`): looks the dashboard up by the id it is saving, so it cannot pick an
  id-less one. Read, not run.
- Patch-set apply (`patchSetsSlice.ts`): an id-less state is ignored by the upsert guard, so the list keeps its old copy.
  Read, not run.

Ordinary use, no console errors: create and duplicate (1440 and 390), import, combined proposal, first-run template. Load,
switching, the share viewer, backgrounds and the keyless ask drawer are covered by five e2e specs: 23 of 23 passed.

### Overall: PASS

### Non-blocking Suggestions
1. Combined proposal and first-run log nothing for an id-less response. The state is handled, so the owner's condition is
   met, but D3's "the refusal is logged" is true only for the thunks. Either call `reportIdLess` there or narrow the sentence.
2. After an id-less create, duplicate or import, the success toast still appears ("Dashboard "NewOne" created.") beside "No
   dashboard open". The server did create it, so this is accurate, but the dashboard is missing from the list until a reload.
3. With the id-less item first in the list, no dashboard opens although a real one exists, because `fetchDashboards` computes
   the load target from the unfiltered list. Filtering before `getMostRecentDashboardId` would open the real one.
4. The blank line between the package and local imports of `dashboardsSlice.ts` was removed, which keeps the file at exactly
   400 lines. The next change there will need a split.
