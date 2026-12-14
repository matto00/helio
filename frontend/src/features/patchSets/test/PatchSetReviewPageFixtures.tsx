import { configureStore } from "@reduxjs/toolkit";
import { render } from "@testing-library/react";
import { Provider } from "react-redux";
import { MemoryRouter, Route, Routes, useLocation, useNavigate } from "react-router-dom";

import { nameIndexReducers } from "../../../test/nameIndexReducers";
import { dashboardsReducer } from "../../dashboards/state/dashboardsSlice";
import { panelsReducer } from "../../panels/state/panelsSlice";
import { toastsReducer } from "../../toasts/state/toastsSlice";
import { patchSetsReducer } from "../state/patchSetsSlice";
import { PatchSetReviewPage } from "../ui/PatchSetReviewPage";
import type { Dashboard } from "../../dashboards/types/dashboard";
import type { Panel } from "../../panels/types/panel";
import type {
  PatchSet,
  PatchSetApplyResponse,
  PatchSetPreviewResponse,
  PatchSetUndoResponse,
} from "../types/patchSet";

export const defaultMeta = {
  createdBy: "system",
  createdAt: "2026-01-01T00:00:00Z",
  lastUpdated: "2026-01-01T00:00:00Z",
};

export const demoDashboard: Dashboard = {
  id: "dash-1",
  name: "Ops",
  meta: defaultMeta,
  appearance: { background: "transparent", gridBackground: "transparent" },
  layout: { lg: [], md: [], sm: [], xs: [] },
};

export const demoPanel: Panel = {
  id: "panel-1",
  dashboardId: "dash-1",
  title: "Revenue",
  type: "output",
  meta: defaultMeta,
  appearance: { background: "transparent", color: "inherit", transparency: 0 },
  config: { outputId: "output-1", controls: [] },
};

export const explicitPatchSet: PatchSet = {
  summary: "Explicit rename",
  edits: [{ target: { kind: "panel", id: "panel-2" }, op: "update", patch: { title: "Renamed" } }],
};

export function samplePreview(title: string): PatchSetPreviewResponse {
  return {
    edits: [
      {
        index: 0,
        kind: "panel",
        op: "update",
        before: { id: "panel-1", title: "Revenue" },
        after: { id: "panel-1", title },
        impact: [],
      },
    ],
  };
}

// `resultingState.dashboardId` mirrors what a real `POST /api/patch-sets/apply`
// response carries for a panel edit (the full `PanelResponse` shape) — needed
// so `patchSetsSlice`'s post-apply cache invalidation (skeptic
// evaluation-1.md CR1) has a dashboard id to invalidate/re-fetch.
export const sampleApplyResponse: PatchSetApplyResponse = {
  edits: [
    {
      index: 0,
      status: "applied",
      resultingState: { id: "panel-2", dashboardId: "dash-1", title: "Renamed" },
    },
  ],
};

// HEL-413: same edits, but journaled (applicationId present) -- the case that should surface an
// "Undo" toast.
export const sampleApplyResponseWithApplicationId: PatchSetApplyResponse = {
  ...sampleApplyResponse,
  applicationId: "app-1",
};

export const sampleUndoResponse: PatchSetUndoResponse = {
  edits: [{ index: 0, status: "restored" }],
};

export function makeStore() {
  return configureStore({
    reducer: {
      ...nameIndexReducers,
      patchSets: patchSetsReducer,
      panels: panelsReducer,
      dashboards: dashboardsReducer,
      toasts: toastsReducer,
    },
  });
}

/** Renders a route probe alongside the page so a test can assert navigation happened without
 *  mocking react-router internals — mirrors ProposalReviewPage.test.tsx's own HomeProbe. */
export function HomeProbe() {
  const location = useLocation();
  const navigate = useNavigate();
  return (
    <div>
      <div data-testid="home-route">{location.pathname}</div>
      <button type="button" onClick={() => navigate(-1)}>
        history back
      </button>
    </div>
  );
}

export function renderPage(routeState?: { patchSet: PatchSet }) {
  const store = makeStore();
  const result = render(
    <Provider store={store}>
      <MemoryRouter
        initialEntries={[{ pathname: "/patch-sets/review", state: routeState ?? null }]}
      >
        <Routes>
          <Route path="/patch-sets/review" element={<PatchSetReviewPage />} />
          <Route path="/dashboards" element={<HomeProbe />} />
        </Routes>
      </MemoryRouter>
    </Provider>,
  );
  return { ...result, store };
}
