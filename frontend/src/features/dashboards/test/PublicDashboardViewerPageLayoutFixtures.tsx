// HEL-1587 — the public share viewer lays panels out from the dashboard's stored layout (read-only, the signed-in
// grid's own config), renders text/markdown/image/divider content through the shared renderers (hostile content
// inert) and shows a form panel as a disabled, non-submittable preview. Real react-grid-layout; only the container
// width measurement is driven by the test (`mockContainerWidth`).

import { configureStore } from "@reduxjs/toolkit";
import { render } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { Provider } from "react-redux";
import { PublicDashboardViewerPage } from "../ui/PublicDashboardViewerPage";
import { authReducer } from "../../auth/state/authSlice";
import { panelsReducer } from "../../panels/state/panelsSlice";
import { makeImagePanel, makeMarkdownPanel } from "../../../test/panelFixtures";

export const mockWidthListeners = new Set<(w: number) => void>();

export const item = (panelId: string, x: number, y: number, w: number, h: number) => ({
  panelId,
  x,
  y,
  w,
  h,
});
export const markdownPanel = makeMarkdownPanel({
  id: "md",
  dashboardId: "dash-1",
  title: "Story",
  config: { content: "# Headline of the story\n\nBody **text**." },
});
// The fixture helper keeps only url/fit, so the caption is set on the config directly.
export const imagePanel = {
  ...makeImagePanel({ id: "img", dashboardId: "dash-1", title: "Photo" }),
  config: { imageUrl: "/api/uploads/image/abc", imageFit: "cover", caption: "A caption" },
};

export function renderViewer(authenticatedUserId?: string) {
  const store = configureStore({
    reducer: { auth: authReducer, panels: panelsReducer },
    preloadedState: authenticatedUserId
      ? {
          auth: {
            currentUser: {
              id: authenticatedUserId,
              email: "owner@helio.test",
              displayName: null,
              avatarUrl: null,
              createdAt: "2026-01-01T00:00:00Z",
              tier: "free",
            },
            status: "authenticated",
            submitStatus: "idle",
            mfaChallenge: null,
          } as never,
        }
      : undefined,
  });
  const ui = (
    <MemoryRouter initialEntries={["/dashboards/dash-1/panels?token=tok"]}>
      <Provider store={store}>
        <Routes>
          <Route path="/dashboards/:dashboardId/panels" element={<PublicDashboardViewerPage />} />
        </Routes>
      </Provider>
    </MemoryRouter>
  );
  return render(ui);
}
