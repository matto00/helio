// HEL-1027 design.md D4/D10 (tasks 4.1/4.3/4.6) — `usePanelSortFilter` owns the authoritative
// sort/filter state driving a table panel's server-side round trip. See the hook's own doc
// comment for the full contract.

import { configureStore } from "@reduxjs/toolkit";
import type { PropsWithChildren } from "react";
import { createElement } from "react";
import { Provider } from "react-redux";
import { panelsReducer } from "../state/panelsSlice";
import { toastsReducer } from "../../toasts/state/toastsSlice";
import type { Output } from "../../pipelines/types/output";
import { dashboardsReducer } from "../../dashboards/state/dashboardsSlice";
import { seedOwnedDashboard } from "../../../test/seedOwnedDashboard";

export function makeOutput(overrides: Partial<Output> = {}): Output {
  return {
    id: "output-1",
    pipelineId: "pipeline-1",
    ownerId: "u1",
    name: "Out",
    kind: "table",
    config: {},
    schema: [],
    createdAt: "",
    updatedAt: "",
    ...overrides,
  };
}

export function makeStore() {
  const store = configureStore({
    reducer: {
      panels: panelsReducer,
      toasts: toastsReducer,
      dashboards: dashboardsReducer,
    } as never,
  });
  seedOwnedDashboard(store);
  return store;
}

export function wrapper(store: ReturnType<typeof makeStore>) {
  return function Wrapper({ children }: PropsWithChildren) {
    return createElement(Provider, { store } as never, children);
  };
}
