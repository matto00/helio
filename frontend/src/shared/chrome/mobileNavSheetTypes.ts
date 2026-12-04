import type { CreateActionResult } from "../../features/dashboards/hooks/useCreateDashboardAction";
import type { PickerEmptyStateCopy } from "./pickerEmptyState";

export interface MobileNavSheetItem {
  id: string;
  name: string;
  isActive: boolean;
  /** Optional secondary line under the name (Type Registry "Pipeline: <name>"
   * provenance, HEL-270). Other sections leave it unset and render name-only,
   * matching the desktop sidebar's `SidebarItem.subtitle`. */
  subtitle?: string;
}

export interface MobileNavSheetProps {
  open: boolean;
  onClose: () => void;
  title: string;
  items: MobileNavSheetItem[];
  onSelect: (item: MobileNavSheetItem) => void;
  /** Icon/title/description for the empty branch's `EmptyState` — see
   *  `pickerEmptyState.tsx` (HEL-773 design.md D11, replacing the retired
   *  `emptyMessage` string prop). */
  emptyState: PickerEmptyStateCopy;
  /** Header (list-branch) create action — `null` for sections with none.
   *  Suppressed whenever the empty branch renders instead (design.md D6). */
  createAction: CreateActionResult | null;
  /** Empty-branch CTA — `null` for sections with none. Registry sets ONLY
   *  this slot (design.md D7). */
  emptyCreateAction: CreateActionResult | null;
  /** HEL-590 (evaluation-1.md CR4) — an optional per-item secondary action rendered as a small
   *  trailing button, e.g. dashboards' "Share". Returns `null` for an item with no secondary
   *  action (every section but dashboards, today) so the button is simply omitted for that row.
   *  Distinct from `onSelect`: clicking it does NOT select the item or close the sheet. */
  secondaryAction?: (item: MobileNavSheetItem) => { label: string; onClick: () => void } | null;
  /** HEL-1782: an optional row after the list (the dashboards sheet's "Build your own dashboard"). Choosing it runs the
   *  action and closes the sheet, like choosing an item. */
  footerAction?: { label: string; run: () => void } | null;
}
