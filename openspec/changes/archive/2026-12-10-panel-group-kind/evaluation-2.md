## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `7081c9afd15d17176e0124d1da045c1b94957f1d`. Base `cda3da4d7b9011456ac4f2ae9c6ac235d8b16f0f`, resolved live. I read the
cycle-2 delta `808113a93..7081c9afd` (3 commits) in full, plus targeted full-file reads.

Evidence directory: `/home/matt/Development/helio/.concertino/runs/HEL-2028/evidence/.concertino/scratch/HEL-2028/` (the `eval2-*`
files, each persisted when it was captured). No claim here rests on mtimes; each rests on a measured DOM value, an HTTP
status, a cited line or a fresh gate run.

### Gates I ran myself (fresh, in WORKTREE_PATH)

| Gate | Result |
| -- | -- |
| `npm run lint` / `format:check` / `typecheck` / `check:schemas` | all pass |
| `npm test` (root jest, then frontend jest, 3 workers, lane DB) | root 128 suites / 1309 tests; frontend 1139 suites / 11681 tests; all pass |
| `npm --prefix frontend run build` | pass |
| `sbt testFull`, 8 shards (`nice -n 19 sbt -J-Xmx3g`) | 12,800 succeeded, 0 failed (16 pre-existing assumption cancels) |
| `e2e/hel2028-panel-groups.spec.ts` + `e2e/hel2028-panel-group-editing.spec.ts` (2 workers, lane DB, DEV_PORT 7460) | 7/7 pass (settle light 1966 ms, dark 1991 ms) |
| file length | no changed file over 400 lines (largest `dashboardsSlice.ts` 398) |

On the executor's process note (`sed -i` edits, `>` redirects to scratch): nothing in this verdict rests on its redirected
output. Every gate above is my own run, and the red and mutation records were checked only for content (each records its command
and a red result; `mutation-run-e2e-edit-fit.txt` shows the expected red, 12 px overflow).

### Cycle-1 change requests: verified

| CR | Status | How verified |
| -- | -- | -- |
| 1 `auto` arrangement | done | `autoStoryArrangement` (media-left at 8 or more lg-equivalent columns, else stack). Running app at 1920: a stored `auto` group at w 12 has its text at x 1122, beside the image (`media-left`); the w 6 group stacks. |
| 2 role defaults wired | done | `storedGroupStoryRoles` calls `defaultGroupRoles`/`resolveGroupRole`; `mutation-run-frontend-roles.txt` 5 red. |
| 3 edit-mode clipping | done | Edit mode at 1920: every group's content scrollHeight equals its clientHeight (0 overflow) for stored, automatic and a group made via Add panel → Group while editing (no reload). The automatic group's item carries `react-resizable-hide`, so its handle is `display: none`. |
| 4 hero warning | done | Saving two heroes shows a warning toast after the modal returns to view (`eval2-hero-warning-toast-dark.png`). |
| 5 flush result + delete flush | **partly**: see Phase 1 item 1 | `layoutFlushRegistry`, `deletePanel` awaits it, tests in `panelThunks.deleteGroup.test.ts`. |
| 6 one-member import | done | `DashboardSnapshotImport` uses `GroupConfigRemap.validateImportShape`; red run then green in `PanelGroupSurvivalSpec`. |
| 7 stored members never auto-grouped | done | Phone at 390: the two same-title members of "Narrow story" draw as two panels, not one story; all 7 member panels present. Viewer, home and tidy use the exclusion. |
| 8 styling | done | `GroupPanels.css`, `IconButton`, `cmd-btn--primary`, every token defined in `theme.*.css`. Running app: `eval2-group-settings-dark.png`, `eval2-groupstep-light.png` (kind label tells same-title rows apart). |
| 9 non-serializable thunk arg | done | `flushLayout` removed from the thunk arg; group saves log no console error or warning (session log: only the pre-login `401 /api/auth/me`). |
| 10 selector memoised | done | `GroupRenderer` selects `state.panels.items` and builds the map with `useMemo`; no react-redux warning. |
| 11 arrangement error | done | `StoryPanelCard` shows a `role="alert"` message on a rejected write; covered by `StoryPanelCard.stored.test.tsx`. |
| 12 PATCH rejections + mutations | done, one guard unpinned | `PanelGroupPatchRejectionSpec` (6 cases). M1 caught (4 red); M2 survived, see Non-blocking. |
| 13 dangling resubmit | done | `PanelPatchOps` always validates `members`; red then green. |
| 14 orphaned doc | done | `PanelServiceHelpers.scala:122-125`. |
| 15 tasks/design | done | `tasks.md` and the design's "Cycle 2 changes" match the code; 9.7 honestly open. |

### Phase 1: Spec Review — FAIL

Issues:

1. **A membership write can still discard an unsaved layout edit.** Spec (panel-group-type): "Before any of these writes the
   client SHALL wait for any pending or in-flight layout save to settle, so a membership write never discards an unsaved layout
   edit". Design D3: "`"failed"` = a rejected save, **or a 409 rebase that leaves the layout still pending**; it aborts the
   membership write". `useLayoutSave.ts:286-292` handles exactly that case (`action.meta.rebased && !adopted`: "Edited during the
   409 round trip … keep the old baseline AND version", `setLayoutPending(true)`) and returns `"ok"`.
   - `updatePanelGroup`, `deletePanel` and `GroupStep` then proceed. `dashboardLayoutAdopted` (`dashboardsSlice.ts:241-246`)
     replaces the store layout with the server's, so the still-pending local edit is overwritten. That is the exact loss the
     requirement names.
   - The fulfilled path has the same gap. It returns `"ok"` even when `pending` is computed `true` (`useLayoutSave.ts:301-304`:
     the user edited while the PATCH was in flight), and the adopt that follows drops that edit too.
   - No test covers either branch: grep for `rebased` in the flush and thunk tests finds nothing.
2. Task 9.7 (MCP read) is still open. Code check: helio-mcp `getDashboard` returns `/api/dashboards/:id/export` panels as they
   are (`helioApi/dashboards.ts:80-83`), and its viewer path maps `type` and `config` through with no kind switch. No helio-mcp
   read parses a closed panel-kind enum (the enums found are on write tools only). The export path is covered by
   `PanelGroupSurvivalSpec`. I judge the read risk covered for slice 1; no change request.

Passed: every other slice-1 AC and the cycle-1 CRs above.

### Phase 2: Code Review — FAIL

Issues:

1. `useLayoutSave.ts:286-304`: see Phase 1 item 1 (wrong result value on two branches, untested).
2. **The group detail view has no inset.** `GroupPanels.css:54-58` sets `.group-renderer { margin: 0; padding: 0 }`. The detail
   modal's `.panel-detail-modal__view-body` adds no padding of its own ("form/view-body sections … own their own padding",
   `PanelDetailModal.css:16-18`). So the member list sits flush against the dialog's left edge: text at x 361 in a dialog at
   x 360, measured at 1920 in dark (`eval2-hero-warning-toast-dark.png`). DESIGN spacing scale: give it the view-body inset the
   other renderers use (`var(--space-5)` horizontally, as the form sections do).

Fine: `layoutFlushRegistry` is module state with a self-scoped clearer, and it is registered in
`sessionModuleStateAllowlistApp.ts` with a reason. The membership validation change is minimal and commented. The import uses
the remap shape for groups only. Kind labels are a closed map with a fallback. All new CSS uses defined tokens.

### Phase 3: UI Review — FAIL

Run on fresh servers (`start-servers.sh` with the lane DB, ports 7460 and 10367), light and dark themes, at 1920 and 390.

Issues:

1. The group detail view's text touches the dialog edge (Phase 2 item 2).

Passed:
- View mode at 1920: the automatic news-overview pair is one stack card; the wide stored `auto` group is media-left; the narrow
  one stacks. No group content overflows, and the panel below sits 12 px under the last group (1932 → 1944).
- Edit mode: no clipping, the automatic group is not resizable, and a group created while editing is content-fit with no reload.
- The editor and the create step are styled in both themes. The hero warning toast shows.
- Phone at 390: no lost panel, and stored members are not auto-merged.
- No console error or warning in any flow.

### Overall: FAIL

### Change Requests

1. **Make `persistLayout` report `"failed"` whenever the layout is still unsaved when its write settles**
   (`useLayoutSave.ts:286-304`):
   - the `rebased && !adopted` branch;
   - the fulfilled branch when `pending` is `true`.

   Then a membership write, group create and group delete stop with `LAYOUT_FLUSH_FAILED_MESSAGE` instead of adopting the
   server's layout over the user's edit. (Alternative: flush again until nothing is pending, then answer `"ok"`, bounded to one
   retry.) Add tests, red first:
   - a 409-rebased save with a local edit makes `flushLayoutNow()` resolve `"failed"`, and `updatePanelGroup` rejects without
     calling the PATCH or dispatching `dashboardLayoutAdopted`;
   - the same through `deletePanel` for a group.
2. **Give the group detail view its inset** in `GroupPanels.css`: replace `.group-renderer { padding: 0 }` with the modal
   view-body inset (`padding: var(--space-3) var(--space-5)`, or whatever the sibling renderers use; match one). Check it in the
   running app in both themes.

### Non-blocking Suggestions

- **M2 (member-row lock in `createGroup`) survives mutation.** The executor's reasoning holds: the dashboard-row lock already
  serialises two creates, and what the member lock orders (a concurrent member delete or patch) ends in a tolerated dangling id at
  worst. Recorded and disclosed, which meets C12. If kept, a comment on `lockRows` naming the race it orders would help the next
  reader.
- **Media-left/right reserve 16:10, not 16:9** (design D5 says "Hero media reserves a 16:9 slot"). The deviation is recorded in
  tasks 6.5. Leave it to the final gate or the owner. The measured settle times (about 2 s in both themes) do not suggest a visible
  jump.
- **The markdown member's 512 px slot cap** is unchanged and recorded for the final gate (design "Cycle 2 changes").
- The drag handle is still named "Move <title> story" for stored groups (the actions menu now says "group actions"). Consider
  "Move <title> group".
- The create step's checkboxes are native and use the browser's blue accent. If the repo has a shared checkbox or an
  `accent-color` convention, use it (skeptic's call).

### Process notes

- I started and stopped my own servers (`STOPPED ports=7460,10367`). I deleted my throwaway user by exact id
  (`buildUserDeleteSql`, count 0 after) and removed my cookie jar. The shared browser is left on `about:blank`. I ran no shell
  pipes on test runs.
