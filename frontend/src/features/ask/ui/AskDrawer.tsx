import { useEffect, useRef } from "react";

import { useAppSelector } from "../../../hooks/reduxHooks";
import { askPanelTitle } from "../askPanelTitle";
import { BottomSheet } from "../../../shared/motion/BottomSheet";
import { useRestoreFocusAfterClose } from "../../../shared/chrome/useRestoreFocusAfterClose";
import { AskPanel } from "./AskPanel";

interface AskDrawerProps {
  open: boolean;
  onClose: () => void;
  dashboardId: string;
  panelId: string;
  /** Where focus returns when the opener was a menu item that has unmounted (the kebab trigger): matched on close when focus
   *  landed on `body` or a disconnected node (the `restoreFocusSelector` precedent of the share dialog). */
  restoreFocusSelector?: string;
}

/** HEL-2031: "Ask about this panel" (HEL-1746's drawer), on the shared `BottomSheet` (a 540px dialog above 768px, the swipe sheet at and below it;
 *  no feature CSS sets its width). Focus moves to the question field on open; `Modal` returns it to the opener on close. */
export function AskDrawer({
  open,
  onClose,
  dashboardId,
  panelId,
  restoreFocusSelector,
}: AskDrawerProps) {
  const fieldRef = useRef<HTMLTextAreaElement>(null);

  useEffect(() => {
    if (!open) return;
    // The dialog is shown by Modal's own effect, after this component's: focus the field once it can take it.
    const timer = window.setTimeout(() => fieldRef.current?.focus(), 0);
    return () => window.clearTimeout(timer);
  }, [open]);

  useRestoreFocusAfterClose(open, restoreFocusSelector);

  // Derived from the store on every render (never kept in ask state), so a rename while open shows, and HEL-2055's
  // keep-mounted-through-exit still holds.
  const panelTitle = useAppSelector(
    (state) => state.panels.items.find((panel) => panel.id === panelId)?.title,
  );
  const fullTitle = askPanelTitle(panelTitle);

  return (
    <BottomSheet
      open={open}
      // Modal has no heading-attribute passthrough: the span carries the desktop tooltip, `ariaLabel` the plain-string name.
      title={<span title={fullTitle}>{fullTitle}</span>}
      ariaLabel={fullTitle}
      size="md"
      onClosed={onClose}
      className="ask-drawer"
    >
      <AskPanel scope={{ kind: "panel", id: dashboardId, panelId }} fieldRef={fieldRef} />
    </BottomSheet>
  );
}
