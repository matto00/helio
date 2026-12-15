## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 3db06dcd602856f6dc233d4072b6b7894797aa77. The artifacts are untracked and were read from the worktree.

The approach (D1-D5) is sound. The refusal is for artifact errors: one wrong safety-checklist answer, one wrong
known-gaps list, and one test description that can pass without proving its point. All are text edits to design.md and
tasks.md.

### What I verified (with evidence)

- `assert-cwd.sh`: READY. Both constraint files read in full. The ruling in `events.jsonl` (`escalation.answered`,
  human) matches ticket.md.
- **No overclaim.** The proposal, design, tasks and spec say "not reproduced, cause unknown". AC1 and AC3 are marked as
  waived. No text claims a fix.
- **Call-site list: complete.** A grep of non-test `frontend/src` found the ten listed files with matching counts
  (`publicDashboardService` 6, `shareTokenService` 3, `dashboardService` 7). `askService` has the panel route only. All
  the exported service functions are async. `askPath` runs inside an async function, so a throw becomes a rejection.
- **D3's skeleton claim: true.** I ran the real `derivePanelListGates` over selection x panel status x items x
  dashboards (probe: `.concertino/scratch/HEL-2135/skeptic-design/gates.test.ts`).
  - Selection `undefined`, status `idle`: skeleton. If the fetch is refused, nothing ends it.
  - Selection `undefined`, status `succeeded`, items still held: no skeleton and no empty state, so a blank area (CR3).
  - Selection `null`, status `idle` or `succeeded`: always a handled empty state.
- **D3's fix is in the right place.** Every write to the selection is in `dashboardsSlice` (lines 198, 277, 293,
  ~303, 347, 365, 373, 380, 384). Outside callers (first-run build and template, combined proposal, tabs listener,
  hydration, `DashboardRoute`) go through `setSelectedDashboardId`. With `null`, the tabs listener clears the active tab
  and does not loop. First-run's `navigate("/dashboards/undefined")` reaches "Dashboard not found". `useShelfContent`
  turns a rejected read into `failed`. I found no other path to a permanent skeleton.
- **D5 can coexist with the existing selectors.** I linted 17 snippets against the real config, and against it plus a
  D5-shaped selector (`probe.mjs`, same folder). The new selector reports the template as an `httpClient.get` argument,
  as a `request({ url })` value, inside `apiUrl()`, and inside `fetch`. It does not report `/api/dashboards/import`,
  `"/api/dashboards"` or `/api/dashboard-changes`. Only the first three are reported by the new selector alone.

### Verdict: REFUTE

### Change Requests

1. **design.md, Gate-Chain Implications Checklist: two answers are false.** This worktree has no root `node_modules`.
   It sits inside the main checkout, so Node resolves upward. `createRequire(<worktree>/package.json).resolve("eslint")`
   returns `/home/matt/Development/helio/node_modules/eslint/lib/api.js`, and `node scripts/check-api-url-guard.mjs`
   exits 0 here with no root install.
   - "Does it behave differently from a linked worktree" says no, "with its own `node_modules`". Correct it: the script
     and `eslint.config.cjs` come from the worktree, but ESLint and its plugins come from the main checkout unless the
     worktree root has its own install. A version difference there would change the result.
   - "What happens on its first run" says that without `npm ci` the load fails loudly. That holds only where no ancestor
     directory has `eslint` (CI, or a standalone clone). In a nested worktree it silently uses the main checkout's copy.
   - Make "What does it execute?" agree ("the repo root's `node_modules`").

2. **design.md D5: the known-gaps list is wrong, and the change breaks mutation (f)'s isolation.**
   - String concatenation is not a gap for the normal forms. `httpClient.get("/api/dashboards/" + id + "/panels")`, the
     same with a leading template, and `const B = "/api/dashboards"` are already reported by the existing selectors.
   - These are real gaps, unreported with the new selector: a prefixed template passed to httpClient
     (`${base}/api/dashboards/${id}`), an interpolated earlier segment (`/api/${kind}/${id}`), no slash before the
     expression (`/api/dashboards${suffix}`), a path built by `join`, and code in an `eslint-disable` region. List these,
     or cover the first one in the selector.
   - Selftest mutation (f) rebuilds the array and keeps only selectors containing `:has(> TemplateElement`, so it would
     also drop the new selector (confirmed by running its filter). Its comment says each mutation makes only its own
     gap's cases go red. State that (f) must keep the new selector. Also state that the new selector must not contain
     `:has(> TemplateElement`, or mutation (g) removes it too.
   - `redOn` checks only a non-zero exit and one substring, so it cannot prove "exactly the new cases". State that the
     new mutation compares the full set of failing case names. The new must-report cases must use an `httpClient` or
     `apiUrl` argument. A `fetch(...)` case stays reported by the old selector.

3. **tasks.md 2.1: "a rendered panel area shows no skeleton after an id-less response" can pass without D3.** With panels
   status `succeeded`, which is a user who already has a dashboard open, an `undefined` selection shows no skeleton and
   no empty state. The assertion is then green on current code while the area is blank, and the spec requires a handled
   state. Change the task to assert that the empty state is present ("No dashboard open"), starting from both `idle`
   with no items and `succeeded` with another dashboard's items. Both must be red before D3. In design.md D3, add the
   blank case beside the skeleton case.

### Non-blocking notes

- An id-less response is still added to `dashboards.items` by `upsertDashboardById`, so the list shows an unusable row,
  and `getMostRecentDashboardId` can return its missing id although a real dashboard exists. D3 turns that into `null`,
  which is handled. Not adding the item would be cleaner. If that is done, recheck which empty state then shows.
- D3 gives four line numbers as the lead. The executor must cover all nine writes listed above.
- `dashboardsSlice.ts` is at 398 lines. Put the normaliser in `dashboardsSliceHelpers.ts` and watch task 5.2.
- With selection `null` and panels status `failed`, the page shows the error with no retry button. That is handled and
  existed before this change.
- workflow-state.md says `SKEPTIC_CYCLE: 0` after one completed round.
