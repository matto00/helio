import { useEffect, useRef } from "react";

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

  return (
    <BottomSheet
      open={open}
      title="Ask about this panel"
      size="md"
      onClosed={onClose}
      className="ask-drawer"
    >
      <AskPanel scope={{ kind: "panel", id: dashboardId, panelId }} fieldRef={fieldRef} />
    </BottomSheet>
  );
}
