## Skeptic Report — design gate (round 1, skeptic-design-1.md)

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` printed `READY ... branch=task/check-panel-ask-close/HEL-2055`.
- Artifacts read: ticket.md, proposal.md, design.md, tasks.md, .openspec.yaml (`skip_specs: true`). The lane constraints
  were read as well.
- Hook behaviour: `frontend/src/features/ask/usePanelAskState.ts:30` is
  `closeAsk = useCallback(() => setAsk((prev) => ({ ...prev, open: false })), [])`. The close keeps `dashboardId`,
  `panelId` and `restoreFocusSelector`. design.md's Context matches this.
- Whether keeping the panel is intended: `frontend/src/app/App.tsx:268-277` mounts `AskDrawer` only while
  `ask.dashboardId === selectedDashboardId && ask.panelId !== null`, and passes `open={ask.open}`.
  `AskDrawer.tsx:35` calls `useRestoreFocusAfterClose(open, restoreFocusSelector)`. That hook
  (`shared/chrome/useRestoreFocusAfterClose.ts`) acts on the open-to-closed transition only while the drawer is still
  mounted. `BottomSheet` also needs `open=false` to run its exit. A close that cleared `panelId` would unmount the drawer
  and skip the focus return that HEL-2031's design (archive `2026-12-10-ask-about-this-panel/design.md:101`) requires.
  So "closes keeping the panel" is the intended behaviour, and adding a check is the right choice over renaming.
- Test file today (`usePanelAskState.test.tsx:47-51`): the test only clicks open and asserts `0:true:p1`. It never closes.
  This confirms the ticket's premise.
- The red/green logic holds:
  - The planned assertion is `0:false:d1:p1` after open then close. Output format: unrelated count : open : dashboardId : panelId.
  - The mutation the ticket names (`panelId: null` in closeAsk) would print `0:false:d1:none`, so the test goes red.
  - The current code prints `0:false:d1:p1`, so it passes.
  - The first test's new string `2:false:none:none` keeps the same meaning, with one field added.
- AC coverage:
  - AC1 is covered by tasks 1.2 and 1.3.
  - AC2 is covered by task 1.4 (red run on the mutation, then revert, with `git diff` checked empty) and task 1.5 (green).
- Scope: test file only, plus a .txt evidence file. There is no production, API or schema change, so no contract delta
  is needed.
- No placeholders, TODO or TBD markers, and no contradictions between proposal, design and tasks.

### Verdict: CONFIRM

### Non-blocking notes

- The close button sits in `Shell` and reads `closeAsk` from the same `usePanelAskState()` call. Keep it outside
  `Consumer`, so the first test's identity assertion on `consumerRenders` is unaffected (it does not click close anyway).
- Clearing `dashboardId` as a second, optional mutation would also go red under the planned assertion. It is fine to
  include it, but the ticket does not require it.
