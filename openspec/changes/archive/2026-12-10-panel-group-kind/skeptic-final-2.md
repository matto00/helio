## Skeptic Report — final gate (round 2, skeptic-final-2.md)

I reviewed HEAD `3e7659918501e49f58acb1f6fe82f946f42525fb`. The base is `fdca1a0760b196cebe39675f5ba0dfd663c4725a`, resolved live with
`resolve-review-base.sh` (main/origin) after a fresh fetch. This was a cold review of the whole change. Every claim below comes from the
diff, from tests I ran myself, or from the running lane servers: ports 7460/10367, lane DB `helio_hel2028`, both started by me through
`start-servers.sh` and stopped through `stop-servers.sh`.

Evidence directory (EV): `/home/matt/Development/helio/.concertino/runs/HEL-2028/evidence/.concertino/scratch/HEL-2028/skeptic2/`.

### What I verified (with evidence)

**Spawn guard**
- `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/panel-group-kind/HEL-2028`.

**Round-1 CR1 and CR2: the code**

Diff `3e7659918`:
- `planStory` no longer takes `order`. It ranks by role.
  - The supporting members become one `supporting` section, with rank 2.5: after text, before the table.
  - `pairs: false` keeps a stored group's detail apart from any chart.
- `StoryLayout` with `rolePlacement` splits the sections into three bands: top (metrics), main (media plus body), bottom (supporting row, then detail).
- `storyRoleOfGroupRole("supporting")` now returns the member's own kind role, not `"other"`.
- Design D6 now says placement is by role under every arrangement. Config order only breaks ties. Presets choose only the hero's geometry.
- D5 records the 16:10 choice.

**Red-first, reproduced independently**
- I checked out red commit `5939193e3` into a detached scratch worktree and ran the three suites. Result: `Test Suites: 3 failed, 3 total;
  Tests: 4 failed, 4 passed`. This matches `red-run-final1.txt`.
- The file is a summary, not raw output. Reproducing it myself closes that gap.

**Mutations (run by me, on the fix)**
- (a) `supporting` mapped back to `"other"`: 2 tests fail.
  - storedGroups "a stored role wins over the default";
  - roles "supporting … sized by its kind".
- (b) `rolePlacement={false}` in `StoryPanelCard`: 1 test fails ("headline above the hero and the body").
- Both guards can fail. Afterwards I removed the scratch worktree (`git worktree list` shows 0 entries).

**Jest, fresh run**
- Story, group, seam, editor and grid suites: `Test Suites: 36 passed, 36 total; Tests: 323 passed`.

**Backend, fresh run**
- Command: `nice -n 19 sbt -J-Xmx3g "testOnly com.helio.*PanelGroup*"`.
- The run covered Route, PatchRejection, Batch, Survival and Seam.
- Result: `Tests: succeeded 33, failed 0`; the guard reported `failed=0 aborted=0`.
- Nothing under `backend/` changed since round 1 (`git diff 59c578c10 HEAD` touches only `frontend/`, `e2e/` and `openspec/`), so the
  round-1 live probes of the AC 4 rejections still stand.

**Seam**
- `PanelGroupSeamSpec` sends the real POST, members-PATCH and arrangement-PATCH requests. It compares the parsed response JSON with
  `shared-test-fixtures/panel-group/*.json`, and rewrites them only under `HELIO_UPDATE_FIXTURES=1`.
- `groupSeam.test.ts` reads the same files with `readFileSync` and asserts the decoded shape.
- The pairing is sound.

**Role placement in the running app**

I seeded a stored `auto` group with a scrambled config order: detail, supporting text A, supporting text B, supporting image, headline,
hero image, body (long markdown). A panel sits below it. Results:

- **4 columns (auto resolves to stack), dark.** The y positions are headline 193, hero 231, body 501, supA 1029, supB 1067, supImg 1105,
  detail 1571. The supporting members sit inside `.story-card__supporting` with `data-role` text/text/media.
  The card's scrollHeight equals its clientHeight (1517 = 1517). The card ends at 1640 and the panel below starts at 1652: one 12 px gap.
  EV `roles-narrow-dark.png`.
- **12 columns (auto resolves to media-left), dark and light.** The order is:
  - headline strip;
  - hero on the left (16:10), body on the right;
  - the supporting row: Sup A and Sup B one-line texts side by side, not 320 px slots, with the image in the third column;
  - detail;
  - footer "GROUP · 7 PANELS".
  The panel below is pushed down. In light the card measured 1113/1113 (no scroll) and the gap was 1236 to 1248.
  Light and dark match. EV `roles-wide-dark.png`, `roles-wide-light.png`.
- **media-right (light) and overlay (dark):** the hero geometry changes and the role bands stay. EV `media-right-light.png`, `overlay-dark.png`.
- **Edit mode:** one grid item, content-fit, with a resize handle. Card 2226/2226, below-panel gap 12 px. Handle label
  "Move Roles group group". The group editor modal is on-pattern in dark. EV `group-editor-dark.png`.

**AC 1 (news overview)**
- An image and a long markdown panel with the same title draw as ONE card: one title, one footer ("STORY · 2 PANELS"), image on top, text
  below. The unrelated panel sits under it. Dark, 1600 px. EV `news-dark.png`.

**AC 7 (slice-2 paths)**
- **Share token:** the public list answers `200` with all 9 panels. The viewer draws all 8 non-group panels (the group is dropped and its
  members are drawn as ordinary panels, as design.md says). No crash and no lost panel. EV `share-dark-2.png`.
- **Phone (390x844, owner):** all 8 non-group panels render and there are no error alerts.
- **Duplicate, export and import:** the backend is unchanged since round 1, which probed them live. I accept that evidence.

**File length**
- Every file this PR creates or grows is under 400 lines, except `schemas/panels/panel.schema.json` at 404 lines (+77). See the notes.

**Cleanup**
- I deleted the seeded user by exact id with `buildUserDeleteSql` piped to `psql` on `helio_hel2028`. Afterwards the user and both
  dashboards count 0.
- Servers stopped (`STOPPED ports=7460,10367`). The worktree `git status` is clean.

**mtime**
- No claim in this report rests on mtime or directory ordering.

### Verdict: CONFIRM

### Non-blocking notes

- **The focusable text slot does not scroll.**
  - `StoryPanelCard.tsx` puts `tabIndex=0` on the member `<section>`. That section is not the scroller: its scrollHeight equals its
    clientHeight (512 = 512). The scroller is the inner `.markdown-panel`.
  - With the section focused, ArrowDown, PageDown and Space left `.markdown-panel.scrollTop` at 0 (reproduced twice).
  - One Tab later, Chromium's own focusable-scroller behaviour focuses `.markdown-panel`, and PageDown scrolls it (scrollTop 473).
  - So the text can be reached from the keyboard, but the added tab stop scrolls nothing. The design.md sentence "keyboard-focusable …
    so it can be scrolled from the keyboard" is inaccurate.
  - Fix: move the `tabIndex`/label to the scroller, or drop it.
- **The schema file is slightly over the limit.** `schemas/panels/panel.schema.json` is 404 lines (was 327). This is "~400" and it is a
  contract JSON file (other schemas are already 586). If the rule is read strictly for schemas, split the group `$defs` out.
- **A supporting form, divider or unloaded Output still gets a 320 px slot.** Its kind role is `"other"`, and `"other"` is still a fixed
  320 px slot (`StoryPanelCard.css:103-108`). Text and charts are now sized correctly.
- **Overlay layout:** the headline strip draws above the overlay hero, which carries the group title, so a number sits above the card's
  title. This follows D6 as written; it is a judgment call for slice 2.
- **Menu wording:** the group card menu uses story-role words as kind names, for example "Edit Detail C table…" for a markdown member.
- **Share viewer gap:** a panel below a group keeps its stored y, so there is about 1300 px of empty space where the dropped group stood.
  Name this in the slice-2 inheritance.
- **Group view modal:** its "view" state ("Roles group", Edit) is a plain text list in a full-size modal. It is sparse but functional.
- **Process notes:**
  - The red-run `.txt` records are summaries rather than raw tool output. I reproduced the final-1 red run myself.
  - The Playwright MCP writes `.playwright-mcp/` in the main checkout; that path is gitignored.
