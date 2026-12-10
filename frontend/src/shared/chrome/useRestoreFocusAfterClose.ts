import { useEffect, useRef } from "react";

/** After a sheet/dialog has closed (the dialog is shut and `Modal` has tried to restore focus to its opener), a menu-item opener
 *  has unmounted: focus is on `body` or a disconnected node, so the element matching `restoreFocusSelector` (the menu's
 *  trigger) takes it. Checked after close, not in `onClosed`, which runs while the dialog is still open (the `restoreFocusSelector`
 *  precedent of the share dialog). A no-op while `restoreFocusSelector` is undefined or focus has landed somewhere real. */
export function useRestoreFocusAfterClose(open: boolean, restoreFocusSelector: string | undefined) {
  const wasOpen = useRef(false);
  useEffect(() => {
    if (open) {
      wasOpen.current = true;
      return;
    }
    if (!wasOpen.current) return;
    wasOpen.current = false;
    if (restoreFocusSelector === undefined) return;
    const timer = window.setTimeout(() => {
      const active = document.activeElement;
      if (active === null || active === document.body || !active.isConnected) {
        document.querySelector<HTMLElement>(restoreFocusSelector)?.focus();
      }
    }, 0);
    return () => window.clearTimeout(timer);
  }, [open, restoreFocusSelector]);
}
