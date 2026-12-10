import { useCallback, useState } from "react";

import type { OpenPanelAsk } from "./PanelAskContext";

/** The one ask drawer's state: whether it is open, for which panel, and where focus returns (HEL-2031). */
export interface PanelAskState {
  open: boolean;
  dashboardId: string | null;
  panelId: string | null;
  restoreFocusSelector?: string;
}

/**
 * The shell's ask state with an opener for `PanelAskProvider` and a closer for the drawer. The opener keeps its identity
 * (`setAsk` is stable), so the provider value does not change when the shell re-renders and the panel headers and
 * detail modals that read it through context do not re-render with it.
 */
export function usePanelAskState() {
  const [ask, setAsk] = useState<PanelAskState>({ open: false, dashboardId: null, panelId: null });
  const openPanelAsk = useCallback<OpenPanelAsk>(
    (request) =>
      setAsk({
        open: true,
        dashboardId: request.dashboardId,
        panelId: request.panelId,
        restoreFocusSelector: request.restoreFocusSelector,
      }),
    [],
  );
  const closeAsk = useCallback(() => setAsk((prev) => ({ ...prev, open: false })), []);
  return { ask, openPanelAsk, closeAsk };
}
