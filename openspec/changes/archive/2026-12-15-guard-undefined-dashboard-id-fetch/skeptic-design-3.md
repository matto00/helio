## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 3db06dcd602856f6dc233d4072b6b7894797aa77 (origin/main has no newer commits). The artifacts are untracked
and were read from the worktree.

### What I verified (with evidence)

- `assert-cwd.sh`: READY. Both constraint files read in full. The `escalation.answered` event (human) matches ticket.md.
- **Round 2 CR1 (gate-chain checklist): fixed.** The worktree root has no `node_modules`, and both guard scripts exit 0
  there, so ESLint does come from the main checkout, as the text now says. The rest of the checklist matches the two
  scripts: no git commands, no env file, fixtures in a `mkdtempSync` directory removed in `finally`, one spawn per
  mutation.
- **Round 2 CR2 (D5 and mutation (f)): fixed.** I linted 14 snippets with a D5-shaped selector added to the real config
  (`.concertino/scratch/HEL-2135/skeptic-design-3/probe.mjs`).
  - The new selector alone reports the template inside `httpClient.get`, `httpClient.request({ url })` and `apiUrl()`.
    A `fetch` case is also reported by the old selector, as D5 says. `/api/dashboards/import` is not reported.
  - The prefixed, interpolated-segment and no-slash gaps are real. Concatenation is already reported.
  - Mutation (f)'s current filter drops the new selector, so the planned edit is needed. Mutation (g)'s filter keeps it.
- **Round 2 CR3 (render test and blank case): fixed.** With an `undefined` selection, `derivePanelListGates` gives a
  skeleton for `idle`, and neither skeleton nor empty state for `succeeded` with another dashboard's items. "No dashboard
  open" needs `selectedDashboardId === null` (`PanelListEmptyStates.tsx:81`), so both test starts are red before 3.3.
- **D3's nine writes: correct and complete.** Lines 198, 277, 293, 303, 347, 365, 373, 380 and 384 are the only
  assignments. The slice is 398 lines. The accepted id-less list row matches `upsertDashboardById`.
- **Call-site list: still complete.** A fresh grep matches the ten files. The builder's throw becomes a rejection, since
  the service functions are async and `askPath` runs inside an async function.
- **No overclaim.** Every artifact says not reproduced, cause unknown, AC1 and AC3 waived.
- `openspec validate --strict`, `check:openspec` and `check:spec-structure` pass.

### Verdict: CONFIRM

### Non-blocking notes

1. D5's `join` gap is slightly too wide. `["/api/dashboards", id].join("/")` is already reported by the old selector.
   Only pieces with no `/api` prefix, such as `["", "api", "dashboards", id].join("/")`, go unreported.
2. The "No dashboard open" tests need an owner fixture. For a user who owns nothing, the first-run drop zone replaces
   that state (`wouldShowSharedOnlyEmptyState`).
3. tasks.md has no item for merging origin/main and re-running the lint guard before the final gate. It is in design.md's
   Risks and is binding through driver-constraints-2.md.
4. `test-gate-in-isolation.sh` gives PASS on fixture corruption only, whatever the target's exit code. For task 4.2, also
   check that each transcript records exit code 0.
5. Wrapping nine writes in a 398-line slice can pass 400 lines. Watch task 5.2.
