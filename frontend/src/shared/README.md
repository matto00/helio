# Shared

Cross-feature UI building blocks, split into `chrome/` and `ui/`. No
`features/*/shared` exists — there is no feature-local equivalent to
distinguish from; the split is between these two subdirectories instead.

- `chrome/` — persistent app-shell/navigation components: `SidebarItemList`, `BottomNav`, `MobileNavSheet`, `ActionsMenu`,
  `AccentPicker`, `OverlayProvider`, `ErrorBoundary`. See also `ui/`.
- `folders/` — the kind-agnostic folder UI every foldered list shares (HEL-2035): `FolderGroup`/`UnfiledGroup`/`FolderHeader`,
  `MovePicker`, `FolderCreateForm`, `useFolderReveal` and the drag-to-move layer (`useFolderDrag`). Data and callbacks
  come in as props; the dashboards, sources, pipelines and connectors lists wire them to their own state.
- `motion/` — motion tokens, `BottomSheet` and the entrance, slide and indicator hooks that honour the user's motion
  preference.
- `session/` — session-scoped client state helpers (the module-state allowlist and the sign-out reset).
- `ui/` — generic, feature-agnostic UI primitives: `Modal`, `Toast`,
  `IconButton`, `FormField`, `Skeleton`, `DataGrid`, `Select`, `Toggle`,
  `Spinner`, `StatusChip`, `EmptyState`. See also `chrome/`.

**Belongs here:** components any feature could render, with no feature-domain
knowledge.
**Does not belong here:** a component that only makes sense within one
feature's own UI — that lives in that feature's `ui/`.
