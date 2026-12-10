## Skeptic Report — design gate (round 5, skeptic-design-5.md)

Reviewed at HEAD cda3da4d7b9011456ac4f2ae9c6ac235d8b16f0f. The change dir is untracked, so this review covers the
planning artifacts only: ticket.md, proposal.md, design.md, tasks.md, prototype-measurements.md and the four spec
deltas. I checked them against the live tree. I started no servers, read no env file, and wrote no scratch.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/panel-group-kind/HEL-2028`.
  I read lane-constraints.md in full.
- **Migration number:** after `git fetch`, `git ls-tree origin/main` shows V156 as the highest migration
  (`V156__soften_dashboard_appearance_presets.sql`), so V157 is still free.
- **Round-4 CR 1 (unmapped member ids on duplicate and import): resolved in substance.**
  - D9 now says both paths remap with `idMap.get` and DROP an unmapped id. They never carry a source id across and
    never call `idMap(...)`.
  - Import shape-checks the result as a `400`: a repeated id, a member that is a group, an unknown role or
    arrangement, or more than 8 members. It accepts a group left with fewer than 2 members by the drop, which matches
    D3's tolerance.
  - The panel-group-type spec has a matching requirement and the scenario "Duplicate and re-import after a member's
    Output was deleted". Task 3.1 implements it and task 9.1 tests it ("Output-delete cascade leaves a readable group
    which then duplicates and export-imports").
  - This matches the tree. `DashboardSnapshotRepository.scala` builds duplicate's `idMap` from live rows and uses
    `idMap.get` for layout items. Import builds its `idMap` from the payload and does the same. The design names the
    `idMap(...)` panel idiom as the thing to avoid.
- **Round-4 non-blocking notes: all four addressed.**
  - **Member settings:** D8 keeps the POC's per-member editor items beside "Group settings". Task 9.4 adds the e2e
    step "a member's own settings open from the stored group's menu".
  - **Batch `warnings`:** D2 says `warnings` is on the single create/update response only. It is absent from list reads
    and from batch responses.
  - **D2 post-lock re-read:** step (3) re-reads the config after the lock and takes the members to re-append from that
    read. If the read shows new members, it locks them in id order and reads again.
  - **Scope:** the cycle-1 backend-first plan is still in Risks.
- **Earlier rounds (1-3) still hold.**
  - **Awaitable flush:** the `LayoutFlush` promise contract, the async `flushLayout` on `SaveStateContext`, and the
    in-flight-then-membership jest case in 9.3 are all still there.
  - **Group delete:** answers `204`, then the client refetches.
  - **Lock order:** panel rows by id, then the dashboard row, which agrees with `panel-row-lock-order`.
  - **Grid set and repair:** one helper on the server, one `gridPanels` selector on the client, and a group case in
    both repair seam tests.
  - **Height model:** stored `h` is a minimum, and D5's forward and inverse maps reject a gesture whose stored
    position would collide.
- **The POC symbols the design builds on exist** in `frontend/src`: `StoryPanelCard`, `storyPlan`, `StoryLayout`,
  `expandCompositeItems` (`storyEditLayout.ts`), `reflowColumns`, `computeStoryGroups` (desktop, `MobilePanelStack`,
  `storyTidy`), `StoryMemberBody`, `PublicStoryCard` (`PublicPanelGrid`, `PublicDashboardViewerPage`),
  `IconThumbnail` and `iconBlocks`. The helio-mcp files D-list names exist: `helio-mcp/src/tools/writeEdits.ts` and
  `placements*.ts`. The grid runs `noCompactor`.
- **The D5 numbers match** prototype-measurements.md: 1004/1004/1002 px for long content and 577/576/575 px for short,
  a 12 px gap, and an edit-mode clip of 650 px at the stored 308 px.
- **AC coverage.** Every slice-1 AC traces to a decision, a task and a proof step:
  - news overview → D7 auto-group `stack`, 9.4;
  - no scrollbar and panels move down → D5, 6.3, 9.4;
  - members keep their own Output, settings and refresh → D6, D8, 9.4;
  - validation → D1, D2, 0.1, 9.1;
  - edit mode → D5, D8, 6.4, 7.x;
  - schemas and the seam test → 3.4, 9.2;
  - slice-2 surfaces → D9, 3.x, 8.1, 9.7;
  - both themes, red-first → 0.x, 9.6.
  "What slice 2 inherits" is stated explicitly.

### Verdict: CONFIRM

The design is sound enough to implement. The round-4 defect is fixed in substance in D9, the spec and the tasks, not
just re-worded. I found no new blocking contradiction, placeholder or uncovered AC.

### Non-blocking notes

- **Import: the cross-group invariant.** Import's shape-check list (D9 and the spec) covers a repeated id within a
  group, but it does not cover one panel listed by two groups in the same payload. A crafted import file could then
  store a panel in two groups, which breaks the "at most one group" invariant. The effects:
  - either group's settings save would fail with "already in another group";
  - deleting one group would put a grid item back for a panel that is still a member of the other.
  Add "a panel listed by two groups" to the import `400` list when implementing 3.1. It is one more check in the same
  pass, and the source dashboard can never produce it through duplicate.
- **Import: foreign ids are dropped, not refused.** A crafted import's foreign member id is now silently dropped. It
  is not a `400`. That is safe, because no cross-dashboard reference survives, and it is consistent with the layout
  idiom. Say so in the PR so a reviewer does not expect a `400`.
- **Auto-grouping on by default changes every surface (D7).** Task 9.5 must actually grep e2e for adjacent same-title
  creates before declaring default-on safe. Do not rely on the absence of failures in a subset run.
- **Scope is large.** Hold to the backend-first cycle 1 (D1-D4, the D9 server parts and the seam) as Risks says.
