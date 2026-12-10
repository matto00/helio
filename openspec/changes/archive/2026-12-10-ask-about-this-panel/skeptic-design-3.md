## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed HEAD `cda3da4d7b9011456ac4f2ae9c6ac235d8b16f0f`. The planning artifacts are uncommitted in the change dir.
This was a read-only review: no servers, sbt, jest or Playwright were run. I reviewed the artifacts on their own
merits and re-derived every check from the tree. I did not rely on rounds 1 and 2.

### What I verified (with evidence)

- **Round-2 CRs are addressed in the artifacts.**
  - D8 and task 5.0 list every e2e consumer.
  - D6 lists every client scope-kind site and decides how the owner pin behaves.
  - D6 and task 4.1a name the `E`-shortcut hazard, plan its fix and add a red test for it.
- **Backend scope-kind sites are complete.** `grep DashboardScope|OutputScope backend/src` finds these production
  match sites:
  - `AskAccess.gate` and `AskAccess.resolve`
  - `AskToolExecutor.scala:101-102` (rows)
  - `AskRoutes.scala:77-78`

  D2 and tasks 2.1–2.5 cover each one. In `AskAccess.resolve`, the `DashboardScope` branch already builds
  `ScopedOutput(oid, panels)` from `findAllByDashboardId(..., accessAlreadyGranted = true)` plus `liveOutputIds`.
  Narrowing that to one panel is feasible, and so is the gate-level 404. D1's premise also holds: `OutputScope` goes
  through `OutputReadAccess.readablePipelineId`, which needs a pipeline grant.
- **Client scope-kind sites are complete.** `grep 'kind === "dashboard"|kind: "dashboard"' frontend/src/features/ask`
  finds these production sites:
  - `askService.ts:56,67`
  - `useAskPin.ts:28,55`
  - `useAsk.ts:18,46`
  - `AskAnswerCard.tsx:49,53,79,103`
  - `AskPanel.tsx:25`
  - `AskDrawer.tsx:56`
  - `types/ask.ts:3`

  Every one is named in D6 or task 4.1/4.2. D6 keeps `id` as the dashboard id, so `AskAnswerCard`'s
  `selectIsDashboardOwner(s, scope.id)`, `panelsSettledFor(s.panels, scope.id)` and `dashboardId: scope.id` keep their
  meaning once the guard is rewritten to `"panel"`. The remaining hits are test fixtures (`AskPanelFixtures.tsx:48`,
  `useAsk.test.tsx`, `AskPanel.tiersAndErrors.test.tsx:90`, `AskAnswerCard.grantee.test.tsx:79`). The type change
  forces these to change at typecheck, and task 4.5 runs typecheck.
- **Removed-entry consumers in e2e and unit tests.** I ran `grep -rl "Ask about this dashboard|askDashboard|onOpenAsk|ask-drawer|AskDrawer"`
  over the repo, excluding node_modules, archive and the change dir.
  - **e2e:** every hit is in D8 or task 5.0. `hel1774-modal-scroll-dashboard-dialogs.spec.ts:4` only passes the
    `"ask-drawer"` case id through `modalScrollExtent/cases.ts`, which is listed.
    `hel1746-ask-ui-dashboard-drawer.spec.ts` reaches the entry through the listed `support/hel1746-ask-ui.ts`
    helpers. The "Dashboard actions" kebab hits outside ask (`hel1773-...viewer-read-only.spec.ts:257`, which already
    expects 0; `hel813`, `hel909`, `hel910` and others, which are owner or editor contexts) are unaffected: the kebab
    still holds Add panel and Refine for those roles.
  - **Unit tests:** `CommandBar.tsx:267` already hides an empty kebab (`dashboardActionItems.length > 0`), so a viewer
    on phone loses the kebab cleanly. `CommandBar.test.tsx:287` ("viewer: the kebab holds only ask") must flip to
    "no kebab". `DashboardMetaRow.editMode.test.tsx`, `.test.tsx`, `.scopeSwitch.test.tsx` and
    `DashboardFreshness.shared.test.tsx` pass an `onOpenAsk` prop that will be removed. Task 4.4 says "update their
    tests" only for roles and narrow-width, but typecheck (4.5) forces the rest. Not blocking.
- **Removed-Output detection exists on the client.** `panelNarrowing.ts:33` defines `isOutputRemoved` as
  `outputAccess === "removed"` (server-derived, HEL-1863). It is already used by `DesktopPanelGrid`,
  `MobilePanelStack` and `PanelDetailModal:50`. D3's client rule is implementable.
- **Panel menu and detail modal sites match D6.** `PanelCardHeader.tsx:76-98` has the three `menuItems` branches
  (removed, canEdit, viewer). `usePanelDetailEditState.ts:93-112` is the document keydown listener that excludes only
  input, textarea and select. The planned fix is correct.
- **Placeholders, ambiguity and scope.** No TODO or TBD. AC1 is covered by 1.4/4.3/4.3a/4.4/5.0. AC2 by 1.2. AC3 by 1.2
  and D5. AC4 by 3.1/5.0/5.1. HEL-2032 items, SourceDetailPanel and warning CSS are untouched.
- **Contract and doc updates beyond the ask specs. This is where the plan has gaps (CR1, CR2).**
  `grep -rn "Ask about" openspec/specs` turned up two hits outside `ask-ui` and `ask-your-data`:
  - `openspec/specs/dashboard-grantee-access/spec.md:255-264` holds the requirement "Grantees can ask about a shared
    dashboard": "A grantee's shell SHALL offer 'Ask about this dashboard'...". Its scenario "Viewer sees the Ask entry"
    expects "the 'Ask about this dashboard' entry is offered".
  - `DESIGN.md:1140-1148` is the binding design standard's meta-row spec. It describes the icon-only **Ask** button
    "Ask about this dashboard" placed before the assistant's, and its move into the overflow menu below about 680 px,
    with focus returning to the menu trigger.

  No artifact plans a delta or an edit for either one.

### Verdict: REFUTE

### Change Requests

1. **Add a spec delta for `dashboard-grantee-access`.** The plan leaves a live requirement that contradicts this change.
   `openspec/specs/dashboard-grantee-access/spec.md:255-264` requires a grantee's shell to offer "Ask about this
   dashboard". This change's `ask-ui` delta says the meta row and command bar "SHALL NOT offer" it. When the change is
   archived, the main spec corpus would hold both a SHALL and a SHALL NOT for the same control, and the
   `dashboard-grantee-access` scenario would describe behaviour the code no longer has.
   - Add `specs/dashboard-grantee-access/spec.md` with a MODIFIED "Grantees can ask about a shared dashboard"
     requirement. Retitle it as needed. It should say that a viewer or editor grantee is offered "Ask about this panel"
     on the shared dashboard's Output panels (the ⋮ menu item and the detail-modal button), and that share, delete,
     duplicate and editing controls stay absent.
   - Update its scenario to match.
   - List `dashboard-grantee-access` under "Modified Capabilities" in proposal.md.
2. **Plan the `DESIGN.md` update.** `DESIGN.md:1140-1148` is the binding frontend standard, and it still describes the
   meta row's **Ask** button and its "Ask about this dashboard" overflow item. Add a task (and a line under proposal
   Impact → Docs) to:
   - remove Ask from the meta-row action list and from the "below about 680px" overflow sentence;
   - record the new placement: "Ask about this panel" in the panel ⋮ menu, before Delete for owners and editors and
     after Inspect for viewers; the detail-modal header button, which also serves the phone; focus returns to that
     panel's ⋮ trigger or to the modal button.

   Otherwise the final-gate design judgment would be made against a standard that contradicts the shipped UI.

### Non-blocking notes

- **"Pin as insight".** The `ask-ui` main-spec requirement (`openspec/specs/ask-ui/spec.md:40-45`) says "On success
  from the dashboard surface, when the signed-in user owns the dashboard, the new Output SHALL be placed". After this
  change the web app has no dashboard surface. Consider MODIFYING it to say "from the panel ask surface", so that D6's
  pin decision is in the spec and not only in the design.
- **RLS coverage for the new route.** The `ask-your-data` requirement "Dashboard grantees ask under row-level security"
  is exercised by `AskGranteeRlsSpec` on the board route only. The panel route is now the web path for every
  dashboard-only grantee. One panel-scope case under the non-BYPASSRLS app pool would guard it cheaply. MEMORY records
  that an RLS parity gap caused a prod outage.
- **Free-tier e2e.** `hel1746-ask-ui-viewer-free-and-errors.spec.ts:155-175` creates an empty "free board" with no
  panels. Since a panel is now needed to open Ask, the free case needs an Output panel, for example a viewer grant on
  the seeded world's board. The executor should plan for this when rewriting the spec.
- **Task 4.4's test list.** It names only the roles and narrow-width tests. `CommandBar.test.tsx:270-288` (the kebab
  items per role, including the viewer kebab disappearing) and the four other `DashboardMetaRow*`/`DashboardFreshness`
  tests that pass `onOpenAsk` also change. Typecheck will catch the prop, but the viewer-kebab flip is a behaviour
  assertion worth stating.
