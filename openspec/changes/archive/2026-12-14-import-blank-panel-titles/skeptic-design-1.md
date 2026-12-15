## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 5461378083b5d878c97ab3bd45ee053cda281dec (origin/main, no implementation yet).

### What I verified (with evidence)

- **Premise (challenge 1): confirmed.** `RequestValidation.scala:37,48-49,149-150`: `normalizePanelTitle` trims and turns
  absent/blank into `"Untitled Panel"`. It never refuses. `PanelCreateBuilder.scala:71` calls it, and the batch path builds
  a `CreatePanelRequest` (`PanelBatchWrites.scala:86-93`). `PanelServiceHelpers.resolvePatch:22-24` refuses a blank title
  with `"title must not be blank"`. `ProposalPanelSupport.scala:40` refuses with `"title is required"`. The ticket's
  "create refuses" is stale; the plan's description is correct.
- **Import passes the title through untouched: confirmed.** `DashboardSnapshotImport.scala:99` (validation build) and
  `DashboardSnapshotRepository.scala:185-195` (all 7 kind constructors) use `entry.title` raw. `DashboardServiceValidation`
  has no title check. `DashboardSnapshotPanelEntry.title: String` is required (`DashboardProtocol.scala:135`), so the
  "absent" case cannot reach import.
- **D1 (challenge 2): sound.** The ticket's AC explicitly hands the refuse-or-default choice to design, so this is not
  a product call the code cannot settle, and no escalation is needed. Create's rule is the right one for a create path.
  The round-trip argument holds: stored blank titles exist and export emits them verbatim, so refusing would break
  re-import of those exports. Normalizing once and passing the normalized payload to both sites is straightforward,
  because `importSnapshot` hands `repairImportedLayoutGeometry(payload)` to the repository after
  `validateImportPanels(payload, …)`. The title does not take part in any validation (config, appearance and outputId
  checks only), so the two sites can only disagree if the executor normalizes at one site and not the other. The
  "evaluator checks one source" instruction covers that (challenge 4).
- **Red tests (challenge 5).** 3.1: the stored title today is `""` / `"   "` / `"  Revenue  "`. No existing backend test
  asserts that a blank title survives import (grep found only a proposal spec using `"   "`), so 3.1 is red on current
  code and nothing else breaks. 3.2: `PanelCardHeader.tsx:214` gives the actions menu the label `"   panel actions"`,
  whose accessible name is `"panel actions"`, and line 143 renders an empty heading. Both 3.2 assertions are red on
  current code.
- **D4 sweep (challenge 3).** I grepped `frontend/src` for `panel.title|panelTitle|group.title|p.title|member.title|
  item.title|…`, excluding test files. Every listed site exists at the cited line, but the list is incomplete (see CR1).
- **Duplicate and patch-set characterisation (challenge 4).** These claims are partly wrong (see CR2 and CR3).
  - Dashboard duplicate copies panel rows (`DashboardSnapshotRepository.scala:~54`), as the design says.
  - Panel duplicate is different. `PanelMutationRepository.duplicate:48-62` builds `"$base (copy)"`, so a stored `""`
    title becomes `" (copy)"`. That is a new title value.
  - Patch-set rollback and undo restore `title = Some(prior.title)` through `panelService.update`
    (`PatchSetApplyRollback.scala:81,327-333`, `PatchSetUndoRestorers.scala:37`, `PatchSetUndoInverse.scala:63`), which
    runs `resolvePatch`. So for a panel with a stored blank title, the undo or rollback of a patch set that touched it
    is refused with `"title must not be blank"`.

### Verdict: REFUTE

### Change Requests

1. **D4 sweep is incomplete.** Add these display sites. All of them render a stored panel title raw, and several build
   blank labels.
   - `features/panels/ui/grid/MobilePanelStack.tsx:351`: visible `<h3>` heading on mobile.
   - `features/panels/ui/removed/RemovedPanelStackItem.tsx:34`: heading. Only line 41 is listed.
   - `features/dashboards/ui/PublicPanelBody.tsx:178,180`: heading and title span. Only line 188 is listed.
   - `features/dashboards/ui/PublicRemovedPanel.tsx:23,25`: not listed at all.
   - `features/panels/ui/renderers/GroupRenderer.tsx:17,32`: the member `<li>` text comes from the `titles` map, and
     `?? "Missing panel"` does not catch `""`. Only line 29 is listed.
   - `features/panels/ui/editors/GroupEditor.tsx:66,141,145,158,166,174`: the `titleOf` map feeds the member name and
     the aria-labels `"Role of …"`, `"Move … up/down"` and `"Remove … from the group"`. `??` does not catch `""`. Only
     line 193 is listed.
   - `features/sources/ui/SourceDeleteConflictNotice.tsx:79`: link text, which is empty for a blank title.
   - `features/sources/utils/sourceReferences.ts:53`: decide it in the design. Do not defer it to the executor. It
     formats stored form-panel titles from the server summary, the same data as the line above.

   Also widen the stated D4 grep so it catches derived maps (`titles`, `titleOf`). As written, the pattern finds these
   sites, but the list omitted them.
2. **Correct the duplicate claim.** Design Context and task 3.5 say duplicate "introduces no new title value". Panel
   duplicate (`PanelMutationRepository.scala:48-62`) turns a blank title into `" (copy)"`. Record this, and say whether
   it is acceptable. It is never blank after trim, so it may well be acceptable. Fix task 3.5's wording so the executor
   is not asked to confirm a false statement.
3. **Record the patch-set rollback/undo hazard for stored blank titles.** `fullPanelInverse` sends the prior blank title
   through the PATCH rule, so undo or rollback of such a panel returns 400. This is pre-existing, and D2 (no migration)
   leaves it in place. Pick one of these and write it in the design:
   - fix it in scope, for example by making the inverse send `None` when the prior title is blank, or by normalizing it;
   - name it as an out-of-scope follow-up, raised through an ESCALATION verdict as the lane constraints require.

   The current Context line, "patch-set panel updates go through the PATCH rule", presents this path as harmless.

### Non-blocking notes

- `shared/resourceNames/entries.ts:10,27`: `str` drops `""` but keeps `"   "`, so an assistant tool step could name a
  whitespace-titled panel as blank. This is low impact once import trims. Consider using the helper or a trim there.
- `home/hooks/useRecentChanges.ts:38` falls back to the Output name, like `keyNumbers.ts`. It is fine to leave as is,
  but list it in the "left as is" set for completeness.
- The "left as is" reasons for `keyNumbers.ts`, `askPanelTitle.ts`, `ProposalReview.tsx` / `CombinedProposalReview.tsx`
  (proposals refuse blank titles) and `toastListeners.ts` are sound. The command palette indexes no panels, so it is
  correctly absent.
- 3.2: also assert one of the newly added sites (for example the mobile heading or the group member list), so the
  mutation check in 3.4 covers more than `PanelCardHeader`.
