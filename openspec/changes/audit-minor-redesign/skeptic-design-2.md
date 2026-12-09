## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed HEAD ab97d9fc63dcb293f882fd7739de533ec56932a8 (the planning artifacts are uncommitted under `openspec/changes/audit-minor-redesign/`). The live review base is a4e28f65fb935af1b921934415b521ee1e24739d (`resolve-review-base.sh`, origin/main).

### What I verified (with evidence)

- **Spawn-cwd guard.** `assert-cwd.sh` printed `READY ambient=.../HEL-2030 branch=task/minor-redesign-audit/HEL-2030`.
- **Artifacts and validation.** I re-read ticket.md, proposal.md, design.md, tasks.md, specs/canvas-style-preference/spec.md and workflow-state.md. `openspec validate audit-minor-redesign --type change` printed "Change 'audit-minor-redesign' is valid".
- **Round-1 CR1 (audit sort): resolved.** Design Decision 5 now records the facts: the API is server-paged and the server sort is fixed. It picks the client-only option (b): sort the page that is shown, and show a caption while a sort is active and more than one page exists. Task 3.4 has a unit-test acceptance signal and files the server-side sort as a follow-up. No API surface is added, so no contract delta is needed.
- **Round-1 CR2 (C1 versus the layout writes): resolved, and no escalation is needed.** I checked the recorded ruling at its source, not at ticket.md's paraphrase. In `.concertino/runs/HEL-2030/events.jsonl`:
  - `escalation.raised` asked "Story groups prototype: ship it behind the helio.storyPanels localStorage flag, or remove/hide it until HEL-2028?" with options `ship-behind-flag` and `remove-until-hel-2028`.
  - `escalation.answered` recorded `["ship-behind-flag","agent-merge"]` with `answer_source: human`. `answer.json` matches.
  - The owner never said "display-only". That word is the orchestrator's gloss in ticket.md (Known gaps) and in proposal.md.
  - The owner chose to ship the prototype as built, behind the flag. Ticket.md's "What changed" says it was built with "edit-mode group moves saving integer member positions only".
  - So the revised C1 (no group entity or membership is persisted; flag-on moves and Tidy may save ordinary integer positions; flag-off behaves as main) is the faithful reading. The earlier "display-only" wording was the one that over-read the ruling.
- **Tree check for C1's flag-off claim.**
  - `tidyLayout.ts` (diff against base): with the flag off it calls the unchanged `compactLayout(entries, cols)`. The only other change is a `panels` argument passed through.
  - `useStoryLayout.ts`: with the flag off, `groupsPlan` is null. Then `derivedLayouts === layouts` and `expandLayout` is the identity.
  - `DesktopPanelGrid.tsx`: `!story.active` routes to the original `interaction.handleLayoutChange`.
  - So task 3.1's flag-off parity tests (tidy and the edit-mode save) can be written and test the right seam.
  - `storyPrefs.ts:22` still returns `IS_DEV`. That is the change task 3.1 must make.
- **Round-1 CR3 (running-app check and AC 4): resolved.**
  - Task 4.6 covers every "What changed" area in light and dark, at 1280px and 390px, on all four canvases and in edit mode. It also covers both "Unverified" items: the pipeline menu at 390px, and the list-page titles with the side nav collapsed and open.
  - Task 4.7 records the story-flag decision on the PR.
  - Task 3.3 now starts with the grep list, as round 1 suggested.
- **Round-1 CR4 (canvas scope and the GET seam): resolved.** The spec requirement now says the canvas applies to "the main content area of every page". That matches `App.canvas.css` (`.app-content`). I checked the dashboard-override clause against `App.canvas.css:56`: `.app-shell[style*="--dashboard-background-override"] .app-content { background-image: none; }`. Task 2.2 and Decision 4 now include the `/api/auth/me` body that carries `preferences.canvas`.
- **Other round-1 notes, picked up.**
  - Canvas wording is consolidated in one capability (Decision 8).
  - Task 4.8 re-checks V156. Today it is still free: origin/main tops out at `V155__sql_sources_tls_mode_grandfather.sql`.
  - Task 4.2 names the `hel1585` support module and says to find its importing specs by grep.
  - Task 4.7 calls out the DESIGN.md "Surfaces are opaque" change.
- **Whole-plan check.** I found no placeholders or TBDs. Every AC traces to a task:
  - AC1 (gate chain): the process itself.
  - AC2 (running-app check): task 4.6.
  - AC3 (canvas seam and schema drift): tasks 2.2, 3.2 and 4.5.
  - AC4 (story-flag decision on the PR): task 4.7.
  - AC5 (Jest, backend tests and CI): tasks 4.3 and 4.4, then CI.
  - AC6 (changed e2e specs): tasks 4.1 and 4.2.

### Verdict: CONFIRM

### Non-blocking notes

- **Fix the "display-only" wording before execution.** `proposal.md` ("stays display-only") and ticket.md's planning-escalation line still say "display-only". That now contradicts C1 and Decision 2. Reword both to the owner's recorded answer (`ship-behind-flag`). Task 4.7 should quote that answer, not the paraphrase, so the PR does not misrecord the ruling.
- **An owner quote in Decision 2 has no source I can find.** Decision 2 attributes "off for everyone unless the browser setting is on" to the owner. I found no such text in the run's events; the recorded answer is only `ship-behind-flag`. Making the flag default-off in the dev server is still justified by the decision's own e2e-leak rationale. Present it as a self-approved decision, not as an owner quote.
- **The canvas spec's Purpose line is stale.** It still says "the work area behind dashboards". Make it match the requirement, which says "main content area of every page".
- **The audit-events-ui delta (task 1.1) should carry task 3.4's behaviour.** That is: a sort applies only within the page shown, and the caption appears while a sort is active and more than one page exists. Otherwise the spec and the code diverge again.
- **For the final gate: arrangement keys survive sign-out.** `sessionStorageAllowlist.ts` keeps the `helio.storyArrangement.<dashboardId>.<normalizedTitle>` keys across sign-out and calls them a display preference. The key names carry a prior user's dashboard ids and panel titles on a shared device. They are written only with the flag on, but the final gate should judge whether they belong in the cleared list (HEL-1634 D5).
