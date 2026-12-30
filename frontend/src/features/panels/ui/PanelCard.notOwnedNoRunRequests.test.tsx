// HEL-2276: a dashboard owned by someone else, and a public one, send neither `POST /api/run-events` nor
// `POST /api/run-reads`. The real fan-out, data hooks and caches run; only the dashboard-scoped reads are faked.

import { act, render, screen } from "@testing-library/react";
import { configureStore } from "@reduxjs/toolkit";
import { Provider } from "react-redux";
import { MemoryRouter, Route, Routes } from "react-router-dom";

import { makeOutputPanel } from "../../../test/panelFixtures";
import { publicPanelsResult } from "../../../test/publicPanelsResult";
import { renderWithStore } from "../../../test/renderWithStore";
import { authReducer } from "../../auth/state/authSlice";
import * as publicService from "../../dashboards/services/publicDashboardService";
import { PublicDashboardViewerPage } from "../../dashboards/ui/PublicDashboardViewerPage";
import { panelsReducer } from "../state/panelsSlice";
import { resetOutputFreshness } from "../state/outputFreshness";
import { scopeOutputToPanel } from "../state/outputMetaCache";
import { PanelCard } from "./PanelCard";

jest.mock("../../dashboards/services/publicDashboardService");
jest.mock("../services/panelStatusService", () => ({
  fetchDashboardPanelStatus: jest.fn(() => new Promise(() => {})),
}));

const panel = makeOutputPanel({
  id: "p-shared",
  dashboardId: "shared",
  title: "Revenue",
  config: { outputId: "out-shared" },
});

const realFetch = global.fetch;
let fetched: jest.Mock;

beforeEach(() => {
  jest.useFakeTimers();
  fetched = jest.fn(() => new Promise(() => {}));
  global.fetch = fetched as unknown as typeof fetch;
  jest.mocked(publicService.fetchPublicOutputMeta).mockResolvedValue({
    kind: "table",
    config: {},
    schema: [{ name: "amount", type: "integer" }],
    ownerId: null,
  });
  jest.mocked(publicService.fetchPublicPanelRows).mockResolvedValue({
    items: [{ amount: 4321 }],
    total: 1,
    offset: 0,
    limit: 200,
    columns: ["amount"],
  });
  jest
    .mocked(publicService.fetchPublicDashboardPanels)
    .mockResolvedValue(publicPanelsResult([panel]));
});

afterEach(() => {
  resetOutputFreshness();
  global.fetch = realFetch;
  jest.useRealTimers();
});

const runRequests = () =>
  fetched.mock.calls.map(([url]) => String(url)).filter((url) => /\/api\/run-/.test(url));

const advance = (ms: number) => act(() => jest.advanceTimersByTimeAsync(ms));

it("a panel on a dashboard the caller does not own", async () => {
  scopeOutputToPanel("out-shared", "shared", "p-shared");
  renderWithStore(
    <PanelCard
      panel={panel}
      theme="dark"
      isDragging={false}
      dashboardId="shared"
      isEditingTitle={false}
      editingTitle=""
      editingTitleError={null}
      isConfirmingDelete={false}
      onMouseDown={jest.fn()}
      onCardClick={jest.fn()}
      onStartEdit={jest.fn()}
      onTitleChange={jest.fn()}
      onTitleKeyDown={jest.fn()}
      onTitleBlur={jest.fn()}
      onRequestDelete={jest.fn()}
      onCancelDelete={jest.fn()}
      onDetail={jest.fn()}
    />,
    { dashboards: { items: [{ id: "shared", name: "Shared", accessRole: "viewer" }] } },
  );
  await advance(60_000);
  expect(screen.getByText(/^4,?321$/)).toBeInTheDocument();
  expect(runRequests()).toEqual([]);
});

it("a public dashboard", async () => {
  const store = configureStore({ reducer: { auth: authReducer, panels: panelsReducer } });
  render(
    <MemoryRouter initialEntries={["/dashboards/shared/panels?token=t"]}>
      <Provider store={store}>
        <Routes>
          <Route path="/dashboards/:dashboardId/panels" element={<PublicDashboardViewerPage />} />
        </Routes>
      </Provider>
    </MemoryRouter>,
  );
  await advance(60_000);
  expect(screen.getByText(/^4,?321$/)).toBeInTheDocument();
  expect(runRequests()).toEqual([]);
});
