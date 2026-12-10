import { createContext, useContext, type ReactNode } from "react";

/** What the shell needs to open the one ask drawer for a panel (HEL-2031 D6). */
export interface OpenPanelAskRequest {
  dashboardId: string;
  panelId: string;
  /** Where focus returns when the opener has unmounted (a menu item): the panel's own menu trigger. */
  restoreFocusSelector?: string;
}

export type OpenPanelAsk = (request: OpenPanelAskRequest) => void;

const PanelAskContext = createContext<OpenPanelAsk | null>(null);

/** Provided once by the authenticated shell, around the routed content. A component rendered without it (the public/share
 *  viewer, an isolated unit test) gets `null` from `useOpenPanelAsk` and renders no ask entry. */
export function PanelAskProvider({
  openPanelAsk,
  children,
}: {
  openPanelAsk: OpenPanelAsk;
  children: ReactNode;
}) {
  return <PanelAskContext.Provider value={openPanelAsk}>{children}</PanelAskContext.Provider>;
}

/** The shell's panel-ask opener, or `null` when there is none (no ask entry is rendered then). */
export function useOpenPanelAsk(): OpenPanelAsk | null {
  return useContext(PanelAskContext);
}

/** The attribute and selector tying a panel's ⋮ menu trigger to the focus return of the ask drawer. */
export const PANEL_ACTIONS_ATTR = "data-panel-actions-for";

export function panelActionsTriggerSelector(panelId: string): string {
  return `button[${PANEL_ACTIONS_ATTR}="${panelId}"]`;
}
