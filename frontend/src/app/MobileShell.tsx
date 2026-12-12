import { isSharedDashboard } from "../features/dashboards/state/dashboardAccess";
import { useAppSelector } from "../hooks/reduxHooks";
import { useLocation } from "react-router-dom";

import { BottomNav } from "../shared/chrome/BottomNav";
import { MobileNavSheet } from "../shared/chrome/MobileNavSheet";
import { PICKER_EMPTY_STATE } from "../shared/chrome/pickerEmptyState";
import { pickerIdForPathname } from "../shared/chrome/sections";
import { usePickerCollectionLoad } from "../shared/chrome/usePickerCollectionLoad";
import { usePickerFolders } from "../shared/chrome/usePickerFolders";
import { usePickerSelection } from "../shared/chrome/usePickerSelection";
import { useShareDialog } from "../features/dashboards/state/shareDialogContext";

interface MobileShellProps {
  isMobileNavSheetOpen: boolean;
  onClose: () => void;
}

/** Phone-only chrome: the bottom tab bar (hidden >=768px via CSS) and the
 * section-item sheet, both driven by `usePickerSelection`. The sheet's open
 * state stays owned by `AppShell` (its trigger button lives in
 * `CommandBar`); this component only reads it and reports close. */
export function MobileShell({ isMobileNavSheetOpen, onClose }: MobileShellProps) {
  const location = useLocation();
  const pickerSelection = usePickerSelection(location.pathname);
  // Mirrors `CommandBar.tsx`'s existing sibling call to the same resolver
  // (design.md D8 — three call sites, all inert) — used only to key into the
  // shared empty-state copy table (HEL-773 design.md D11).
  const pickerId = pickerIdForPathname(location.pathname);
  // HEL-2078: the caller's own folders of this section's kind, requested at phone width only (MobileShell is mounted
  // at every width), so the sheet groups its items like the desktop side list.
  const folders = usePickerFolders(pickerId, pickerSelection.items);
  // HEL-2078 (covers HEL-2095): on a cold deep link to /pipelines/:id nothing else loads the pipelines list at phone
  // width, so the sheet would offer "Build your first pipeline" to a user who has pipelines.
  usePickerCollectionLoad(pickerId);
  const shareDialog = useShareDialog();
  // HEL-1773: only the owner may share a dashboard, so the sheet's "Share" is offered on owned rows only.
  const dashboards = useAppSelector((state) => state.dashboards.items);
  const currentUserId = useAppSelector((state) => state.auth?.currentUser?.id ?? null);

  return (
    <>
      {/* Phone-only section nav — hidden >=768px via BottomNav.css; every
          protected route renders it so no route is a navigation trap
          (notes/mobile-pwa-handoff.md §W3.3). */}
      <BottomNav />
      <MobileNavSheet
        open={isMobileNavSheetOpen}
        onClose={onClose}
        title={pickerSelection.heading}
        items={pickerSelection.items}
        onSelect={pickerSelection.onSelect}
        emptyState={PICKER_EMPTY_STATE[pickerId]}
        createAction={pickerSelection.createAction}
        emptyCreateAction={pickerSelection.emptyCreateAction}
        // HEL-590 (evaluation-1.md CR4) — the phone entry point for the dashboard "Share" action
        // (the desktop sidebar's ActionsMenu already exposes it). Every other section returns
        // `null` (dashboards' `item.id`/`item.name` come directly from the dashboard itself, per
        // `usePickerSelection.ts`).
        footerAction={pickerSelection.footerAction}
        folders={folders}
        secondaryAction={
          pickerId === "dashboards"
            ? (item) => {
                const dashboard = dashboards.find((d) => d.id === item.id);
                if (dashboard === undefined || isSharedDashboard(dashboard, currentUserId)) {
                  return null;
                }
                return {
                  label: "Share",
                  onClick: () =>
                    shareDialog.open({ dashboardId: item.id, dashboardName: item.name }),
                };
              }
            : undefined
        }
      />
    </>
  );
}
