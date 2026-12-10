## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `59c578c10348284920340e7a727d972cd697d622`. Base `fdca1a0760b196cebe39675f5ba0dfd663c4725a`, resolved live
(`resolve-review-base.sh`, `main`/`origin`; equals `origin/main` after a fresh fetch). Cold review: every claim below
comes from the diff, the live lane servers (7460/10367, lane DB `helio_hel2028`) or a screenshot I took.

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/panel-group-kind/HEL-2028`.
- **Migration.** V157 is the next free number: the highest migration on `origin/main` is V156. It follows the V108 pattern.
- **File length.** No file this PR creates or grows is over 400 lines. The largest is `dashboardsSlice.ts` (398, was 378), then
  `PanelDetailModal.tsx` (395) and `PanelRepository.scala` (388, shrank).
- **Server validation (AC 4), probed live** with `curl` against the running backend:
  - a panel already in a group: `400` "already in a group";
  - a group as a member: `400` "cannot be nested";
  - 1 member and 9 members: `400` "2 to 8";
  - an unknown role and an unknown arrangement: `400`;
  - a foreign panel id: `400` "Member panel not found on this dashboard";
  - a group listing itself: `400`;
  - two heroes: `200` with `warnings: ["More than one member has the hero role…"]`.
  AC 4 is met.
- **Slice-2 paths (AC 7), probed live:**
  - `POST /api/panels/:group/duplicate` answers `400` "Duplicating a group is not supported yet".
  - Dashboard duplicate answers `201`: 5 panels, and the copy's group lists 3 members, all live in the copy. The lg layout holds
    only the group and the panel outside it.
  - Export answers `200`, then import `201`: 5 panels, 1 group, all members resolve.
  - No crash and no lost panel. AC 7 is met for the paths I ran. Share-token, phone and MCP were not re-run here; the
    evaluator's e2e covers phone.
- **Seam.** `PanelGroupSeamSpec` runs the real create, members-PATCH and arrangement-PATCH routes and compares them to
  `shared-test-fixtures/panel-group/*.json`. `groupSeam.test.ts` reads the same files. The pairing is sound.
- **Concurrency (`PanelGroupDbio`).** The rows lock in id order before the dashboard row, then the data is re-read. Mutation M2
  survives because the dashboard-row lock alone already serialises two creates on one dashboard. That guard is redundant, not
  missing, and it is disclosed. I accept it.
- **News overview AC (AC 1), running app, dark, 1600 px.** An image and a long markdown panel with the same title draw as ONE
  card: one title, one footer, image on top, text below. The panel below sits under the card.
  Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-2028/evidence/.concertino/scratch/HEL-2028/skeptic/news-light-1600.png`
  (the file name says light, but the capture is the dark theme).
- **Stored group, view and edit mode.** The card's own scroll height equals its client height (937/937), so the group itself
  does not scroll. In edit mode the card is content-fit and the panel below is pushed down. The group editor modal (members,
  role select, move, remove) is on-pattern in light.
  Evidence: `stored-dark-1600.png`; `stored-edit-light.png` and `group-editor-light.png` in my scratch.
- **The `auto` arrangement of a stored group (spec `panel-group-rendering`) FAILS.** Reproduced on two loads, in both themes, by
  screenshot and by DOM measurement. Details are in Change Request 1.

### Verdict: REFUTE

### Change Requests

1. **The stored-group `auto` arrangement does not place members by role, as the spec requires.**

   The spec (`specs/panel-group-rendering/spec.md`, "A group lays its members out by arrangement") says `auto` SHALL place:
   - headlines in a strip along the top;
   - detail full width at the bottom;
   - supporting members in an even row.

   Evaluation-1 CR1 asked for exactly these. Evaluation-2 marked CR1 "done" on the evidence of `media-left` alone.

   **Root cause.** `StoryPanelCard.tsx:113-116` passes `{ order: group.readingOrderIds }` for every stored group. Under
   `planStory`'s `order` option (`storyPlan.ts:108-112`), config order replaces the role order. `StoryLayout.tsx`, unchanged
   from main, has no supporting row. `storyRoleOfGroupRole("supporting")` returns `"other"` (`storedGroups.ts:76-77`), and an
   `"other"` slot is a fixed 320 px block.

   **Measured** in the running app, at 1600 px, dark and light. The group has arrangement `auto` and members in this config order:
   - detail "Detail C";
   - supporting "Sup A";
   - supporting "Sup B";
   - headline "Head D".

   The DOM order and y positions:

   | Member | Role drawn | y | Height |
   | -- | -- | -- | -- |
   | detail | table | 193 | 23 |
   | supporting | other | 232 | 320 |
   | supporting | other | 568 | 320 |
   | headline | metric | 904 | 23 |

   So the headline is at the bottom and the detail at the top. The supporting members are stacked, not in a row, and each one-line
   text sits in a 320 px empty slot. The result is about 600 px of blank card.

   Second case: the stored group image + markdown + `headline` text draws the headline at y 990, below the hero (193) and the
   body (462).

   Evidence:
   - `/home/matt/Development/helio/.concertino/runs/HEL-2028/evidence/.concertino/scratch/HEL-2028/skeptic/roles-auto-dark.png`
   - `/home/matt/Development/helio/.concertino/runs/HEL-2028/evidence/.concertino/scratch/HEL-2028/skeptic/roles-auto-light.png`
   - `/home/matt/Development/helio/.concertino/runs/HEL-2028/evidence/.concertino/scratch/HEL-2028/skeptic/stored-dark-1600.png`

   **Fix.** Under `auto`, place by role, and let config order break ties only within a role. That means:
   - the headline strip first;
   - the hero main;
   - body beside or under the hero (as today);
   - detail last, full width;
   - supporting members in one even row, sized to their content, not a 320 px chart slot.

   Decide what config order means under the presets, and write it into design D6. Add a red-first jest test for the
   detail/supporting/headline case above, and an e2e assertion that a `headline` member is above the hero and a `detail` member
   is below the body.

2. **A non-chart `supporting` member must not get a chart-sized slot.** Mapping `supporting` to `"other"` turns a text,
   markdown or form member into a 320 px block. This is visible as the empty space in the screenshots above. Size a supporting
   member by its kind. It is covered by the CR1 fix, but it needs its own test.

### Rulings on the recorded open items (non-blocking unless noted)

- **16:10 hero slot for media-left/right, against D5's 16:9:** acceptable. D5 said "re-measure", and it is a placeholder ratio.
  Record the measured choice in design.md D5 so slice 2 does not "fix" it back.
- **Markdown member capped at a 512 px slot that scrolls inside the slot:** acceptable. The ticket and the spec both say "a member
  MAY scroll inside its own slot". The group container itself measured scrollHeight == clientHeight, so "the group never scrolls"
  holds. Polish note: the slot shows a fade and no visible scroll affordance. Make sure it is keyboard-scrollable (focusable).
- **Task 9.7 (MCP read) not exercised:** acceptable for slice 1. helio-mcp read tools pass panel JSON through with no closed kind
  list (design Planner Notes). Name it in "What slice 2 inherits".
- **M2 survives (member-row lock):** accepted, as reasoned above.
- **Batch create of a group refused, and batch members-update refused:** accepted as stated simplifications. They are pinned by
  `PanelGroupBatchSpec`, and the error messages are explicit.
- **Import drops foreign or unknown member ids:** accepted. It matches D3's dangling tolerance, and the live import kept every
  panel.
- **Red commits with `git commit -n`:** acceptable. Red runs are red by design, and the following commits pass the hooks. I did
  not re-run the red or mutation records; I read them as files.
- **Executor command shape (sed -i, redirects, one python heredoc):** a process note only. I found no stray artifact in the tree
  (`git status` was clean at review).

### Non-blocking notes

- The drag handle of a stored group is still named "Move <title> story" (also noted by the evaluator).
- A one-line "Below the story" markdown panel body is indented 12 px relative to group member text. This is pre-existing POC
  styling and not this PR's, but it is visible next to a group.
- In view mode, the stored group's arrangement can only be changed through "Edit group…". That is fine.
- Process: I briefly copied three screenshots into the change dir, then removed them by exact path before writing this report.
  `git status` was clean afterwards.
