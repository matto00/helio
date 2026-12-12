import { Plus } from "lucide-react";

import type { MobileNavSheetItem, MobileNavSheetProps } from "./mobileNavSheetTypes";
import { ICON_SIZE } from "../ui/iconSize";

interface MobileNavSheetRowProps {
  item: MobileNavSheetItem;
  secondaryAction: MobileNavSheetProps["secondaryAction"];
  onSelect: (item: MobileNavSheetItem) => void;
  onClose: () => void;
}

/** One item of the sheet: the selection button plus the optional secondary action. Shared by the flat list and the
 *  folder-grouped list so the two cannot drift. */
export function MobileNavSheetRow({
  item,
  secondaryAction,
  onSelect,
  onClose,
}: MobileNavSheetRowProps) {
  const secondary = secondaryAction?.(item) ?? null;
  return (
    <li className="mobile-nav-sheet__item-row">
      <button
        type="button"
        className={
          item.isActive
            ? "mobile-nav-sheet__item mobile-nav-sheet__item--active"
            : "mobile-nav-sheet__item"
        }
        aria-pressed={item.isActive}
        onClick={() => {
          onSelect(item);
          onClose();
        }}
      >
        <span className="mobile-nav-sheet__item-text">
          <span className="mobile-nav-sheet__item-name">{item.name}</span>
          {item.subtitle !== undefined && (
            <span className="mobile-nav-sheet__item-subtitle">{item.subtitle}</span>
          )}
        </span>
        {item.isActive && <span className="mobile-nav-sheet__active-dot" aria-label="Current" />}
      </button>
      {/* HEL-590 (evaluation-1.md CR4) — the phone entry point for dashboard actions the desktop sidebar's
          ActionsMenu already exposes (today, only Share). A distinct button, never inside the selection button above,
          so tapping it doesn't also select the dashboard/close the sheet. */}
      {secondary !== null && (
        <button
          type="button"
          className="mobile-nav-sheet__item-secondary tap-expand-44"
          aria-label={`${secondary.label} ${item.name}`}
          onClick={secondary.onClick}
        >
          {secondary.label}
        </button>
      )}
    </li>
  );
}

interface MobileNavSheetFooterRowProps {
  footerAction: NonNullable<MobileNavSheetProps["footerAction"]>;
  onClose: () => void;
}

/** HEL-1782: the row after the list (the dashboards sheet's "Build your own dashboard"). */
export function MobileNavSheetFooterRow({ footerAction, onClose }: MobileNavSheetFooterRowProps) {
  return (
    <li className="mobile-nav-sheet__item-row mobile-nav-sheet__footer-row">
      <button
        type="button"
        className="mobile-nav-sheet__item"
        onClick={() => {
          footerAction.run();
          onClose();
        }}
      >
        <Plus size={ICON_SIZE.sm} aria-hidden="true" />
        <span className="mobile-nav-sheet__item-text">
          <span className="mobile-nav-sheet__item-name">{footerAction.label}</span>
        </span>
      </button>
    </li>
  );
}
