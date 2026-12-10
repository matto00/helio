## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD cda3da4d7b9011456ac4f2ae9c6ac235d8b16f0f. The change dir is untracked, so this review covers the
planning artifacts only: ticket.md, proposal.md, design.md, tasks.md, prototype-measurements.md and the four spec
deltas. I checked them against the live tree. I started no servers, read no env file, and wrote no scratch.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/panel-group-kind/HEL-2028`.
  I read lane-constraints.md in full.
- **Migration number:** after `git fetch`, `git ls-tree origin/main` shows V156 as the highest migration, so V157 is
  still free.
- **Round-3 CR 1 (awaitable flush): resolved in substance.** D3 now specifies all of the following:
  - `LayoutFlush = (() => Promise<"ok" | "failed">) | null`;
  - `persistLayout` keeps the in-flight PATCH promise, so a flush while the same layout is in flight awaits that save;
  - nothing pending resolves `"ok"`;
  - `"failed"` covers both a rejected save and a 409 rebase that leaves the layout pending, and it aborts the write;
  - reach is through an async `flushLayout` on `SaveStateContext`, for `GroupConfigEditor` and the "Group" picker.
  Task 5.3 carries it, and 9.3 adds the in-flight-save-then-membership-write jest case. This matches the tree's
  current void surfaces, which the design now names as the thing being changed.
- **Round-3 CR 2 (delete response): resolved.** The panel-group-type spec now says only the group create and a
  membership-changing config update carry the dashboard's layout and version. It says "Deleting a group SHALL keep
  answering `204` ... the client SHALL re-read the dashboard". D3 agrees, and `PanelRoutes.scala:106` (`runNoContent`)
  is unchanged.
- **Round-3 notes:** both are addressed.
  - The snap-back now has an inline hint (D5).
  - D2 gives a group delete the same lock order: group and member rows by id, then the dashboard row.
- **Lock order:** D2's sequence (panel rows by id in one statement, then the dashboard row) matches
  `openspec/specs/panel-row-lock-order/spec.md` ("panel rows by id, then dashboard rows by id").
- **Registration sites:** every backend and frontend file D-list names exists in the tree. I checked these by `find`:
  - backend: `PanelBatchWrites`, `PanelPatchApplier`, `PanelMutationRepository`, `PanelLayoutPlacement`,
    `DashboardSnapshotImport`, `PatchSetPreviewPanelProjection`, `LayoutValidator`, `AutoLayoutService`,
    `DashboardLayoutRepair`/`DashboardLayoutRepairWrite`;
  - frontend: `renderSubtypeEditor`, `mobilePanelHeights`, `SaveStateContext`, `PublicPanelGrid`, `PanelContent`, and
    the rest of the list.
- **Presets are grounded:** `storyPlan.ts:46` already defines `stack`, `media-left`, `media-right` and `overlay`
  (overlay puts the title on the image, `StoryLayout.tsx:120-139`). The four preset names are therefore not hand-waved.
- **Agent exclusion mechanism:** `scripts/lib/agentFacingPanelTypes.mjs` `AGENT_SURFACE_EXCLUSIONS` takes a
  `{kind: reason}` entry and `validateExclusions` rejects a bound kind. `group` has no Output or source binding, so the
  planned exclusion is valid.
- **Public list contract:** `public-panel-list-response.schema.json` items `$ref` `../panels/panel.schema.json`. The
  `group` branch therefore flows into the panel list (an additive change, named in the proposal as schema work).
  `replaceContents` (`DashboardContentsService`) builds only proposal panels, so it can never write a group.
- **New defect found, the subject of CR 1:** duplicate and import remap member ids, but the design never says what
  happens to an id that has no map entry.
  - `DashboardSnapshotRepository.scala:31` builds duplicate's `idMap` from LIVE panel rows only, and `:134` builds
    import's from the payload's panels.
  - The house idiom is `idMap.get` for layout items (`:35`, `:137`, unmapped ids are dropped) but `idMap(...)` apply for
    panels (`:54`, `:165`).
  - D3 makes dangling member ids a normal stored state, so an unmapped member id is guaranteed to occur.

### Verdict: REFUTE

Everything from rounds 1-3 is resolved in substance. One new, narrow defect in an AC-covered path remains.

### Change Requests

1. **D9 / task 3.1: specify how duplicate and import treat a member id that is not in the `idMap`. D3 makes that a
   normal state, and both obvious readings of today's design break an AC.**
   - D3 says a stored `group_config` may hold ids of deleted panels, and a group with fewer than 2 live members "stays
     readable". This happens after any Output, pipeline, step or data-source delete.
   - Duplicate builds `idMap` from live panel rows only (`DashboardSnapshotRepository.scala:31`). Export carries the
     config verbatim, so a dangling id has no entry in import's `idMap` either (`:134`).
   - D9 says only "remap member ids through their idMap; import validates groups like a create". That has two readings:
     - **(a)** Remap with `idMap(id)`, the idiom this file uses for panels at `:54` and `:165`. Duplicating such a
       dashboard throws `NoSuchElementException` and returns a 500. That is a crash on the AC's "duplicate ... do not
       crash".
     - **(b)** Keep the unmapped id and let "validates like a create" reject it. Importing the server's own export of
       that dashboard is then a `400` ("Member panel not found on this dashboard", or fewer than 2 members). The import
       fails and its panels are lost.
   - Task 9.7 ("duplicate ... on a dashboard with a group") passes on a fresh group with no dangling member, so the
     tests as planned would not catch this.
   - Revise D9, the panel-group-type spec's "Slice-2 paths" requirement and task 3.1 to state three things:
     - (i) Duplicate and import DROP a member id that has no `idMap` entry, like layout items (`idMap.get`), and never
       carry a source id across.
     - (ii) What import validation does with the result. It must at least accept a group left with fewer than 2 members
       by dropping, consistent with D3's tolerance. Alternatively, it ungroups such a group, but then it must say how
       the members get grid items. A crafted foreign or duplicate member id in an import file is still a `400`.
     - (iii) A test in 9.1 or 9.7: a group whose member's Output was deleted, then the dashboard duplicated and
       export-then-imported. Both succeed, no group in the copy references a source-dashboard id, and no live panel is
       lost.

### Non-blocking notes

- **Member settings reach.** The ticket's "members keep their own settings" relies on the POC's edit-mode menu that
  opens each member's own editor (`StoryPanelCard.tsx:35-38, 162`). D6 says "one card component draws stored and
  automatic groups" but does not say that a stored group's edit menu keeps those per-member editor items next to the
  new group settings. One line in D8, plus an e2e step in 9.4 that opens a member's settings from a stored group, would
  pin it.
- **Batch `warnings`.** The spec puts the hero `warnings` on "the create/update response". It does not say whether the
  batch create and batch update responses carry it. Say "single create/update only", or add it to the batch response
  schemas.
- **D2 step (1) reads the old member list before locking the group row.** Re-read the group's config after the lock
  (step 3) and compute the members to re-append from that fresh read, not the pre-lock one.
- **Scope** is still large. The cycle-1 backend-first split in the Risks section remains the right plan.
