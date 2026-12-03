import { configureStoreOwning } from "../../../test/configureOwnedStore";
import type { PropsWithChildren } from "react";
import { createElement } from "react";
import { Provider } from "react-redux";
import { panelsReducer } from "../state/panelsSlice";
import type { Panel } from "../types/panel";

// HEL-1780 D1: the dashboards this file's panels belong to are held as owned by the caller (explicitly, per file).
export const configureStore = configureStoreOwning("d1", "dashboard-1");

export function makeStore(panel?: Panel) {
  return configureStore({
    reducer: {
      panels: panelsReducer,
    } as never,
    preloadedState: panel
      ? ({
          panels: {
            items: [panel],
            loadedDashboardId: "d1",
            status: "succeeded",
            error: null,
            pendingPanelUpdates: {},
            lastSavedAt: null,
            paginationState: {},
            // HEL-1027 skeptic-final-1.md CR2 — `fetchPanelPage.pending` now writes
            // `latestFetchRequestId[panelId]` unconditionally; an absent field here (unlike the
            // other omitted-but-never-WRITTEN `PanelsState` fields this fixture already skips)
            // throws at runtime instead of silently reading as `undefined`.
            latestFetchRequestId: {},
          },
        } as never)
      : undefined,
  });
}

export function wrapper(store: ReturnType<typeof makeStore>) {
  return function Wrapper({ children }: PropsWithChildren) {
    return createElement(Provider, { store } as never, children);
  };
}
