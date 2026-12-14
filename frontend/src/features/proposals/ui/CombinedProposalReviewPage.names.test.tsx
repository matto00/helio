// HEL-2042 D2a: the combined review page loads the Outputs and sources lists once (when idle) so existing objects are
// named, and shows no false "not found" while they load.
import { configureStore } from "@reduxjs/toolkit";
import { render, screen } from "@testing-library/react";
import { Provider } from "react-redux";
import { MemoryRouter, Route, Routes } from "react-router-dom";

import { connectorsReducer } from "../../connectors/state/connectorsSlice";
import { dashboardsReducer } from "../../dashboards/state/dashboardsSlice";
import { listAllOutputs } from "../../pipelines/services/outputService";
import { fetchAllOutputs, outputsReducer } from "../../pipelines/state/outputsSlice";
import { pipelinesReducer } from "../../pipelines/state/pipelinesSlice";
import { fetchSources } from "../../sources/services/dataSourceService";
import { sourcesReducer } from "../../sources/state/sourcesSlice";
import { combinedProposalsReducer } from "../state/combinedProposalsSlice";
import { CombinedProposalReviewPage } from "./CombinedProposalReviewPage";
import type { CombinedProposal } from "../types/combinedProposal";

jest.mock("../services/combinedProposalService", () => ({ applyCombinedProposal: jest.fn() }));
jest.mock("../../connectors/services/connectorEntityService", () => ({
  fetchConnectors: jest.fn().mockResolvedValue([]),
}));
jest.mock("../../pipelines/services/outputService", () => ({
  ...jest.requireActual("../../pipelines/services/outputService"),
  listAllOutputs: jest.fn(),
}));
jest.mock("../../sources/services/dataSourceService", () => ({
  ...jest.requireActual("../../sources/services/dataSourceService"),
  fetchSources: jest.fn(),
}));

const mockedOutputs = jest.mocked(listAllOutputs);
const mockedSources = jest.mocked(fetchSources);

const OUTPUT_ID = "0b6f7a3e-1c2d-4e5f-8a9b-0c1d2e3f4a5b";
const SOURCE_ID = "9f8e7d6c-5b4a-4392-8170-6f5e4d3c2b1a";
const proposal: CombinedProposal = {
  pipeline: {
    pipelineName: "Sales pipeline",
    roots: [{ sourceId: SOURCE_ID }],
    steps: [],
    outputs: [{ kind: "table", name: "SalesMetrics" }],
  },
  dashboard: {
    dashboardName: "Sales overview",
    panels: [{ title: "Revenue", type: "output", outputId: OUTPUT_ID }],
  },
};

beforeAll(() => {
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.open = true;
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.open = false;
  });
});

function makeStore() {
  return configureStore({
    reducer: {
      combinedProposals: combinedProposalsReducer,
      dashboards: dashboardsReducer,
      connectors: connectorsReducer,
      outputs: outputsReducer,
      pipelines: pipelinesReducer,
      sources: sourcesReducer,
    },
  });
}

function renderPage(store = makeStore()) {
  render(
    <Provider store={store}>
      <MemoryRouter
        initialEntries={[{ pathname: "/combined-proposals/review", state: { proposal } }]}
      >
        <Routes>
          <Route path="/combined-proposals/review" element={<CombinedProposalReviewPage />} />
        </Routes>
      </MemoryRouter>
    </Provider>,
  );
  return store;
}

beforeEach(() => {
  jest.clearAllMocks();
});

describe("CombinedProposalReviewPage names existing objects", () => {
  it("loads Outputs and sources once and names both the bound Output and the existing source", async () => {
    mockedOutputs.mockResolvedValue([{ id: OUTPUT_ID, name: "Revenue by month" } as never]);
    mockedSources.mockResolvedValue([{ id: SOURCE_ID, name: "Orders CSV" } as never]);
    renderPage();
    await screen.findByText("Revenue by month");
    await screen.findByText(/Orders CSV/);
    expect(mockedOutputs).toHaveBeenCalledTimes(1);
    expect(mockedSources).toHaveBeenCalledTimes(1);
    expect(document.body.textContent).not.toContain(OUTPUT_ID);
    expect(document.body.textContent).not.toContain(SOURCE_ID);
  });

  it("claims nothing and prints no id while the lists are loading", () => {
    mockedOutputs.mockReturnValue(new Promise(() => {}));
    mockedSources.mockReturnValue(new Promise(() => {}));
    renderPage();
    expect(screen.getByText("Loading…")).toBeInTheDocument();
    expect(screen.queryByText(/not found/i)).not.toBeInTheDocument();
    expect(document.body.textContent).not.toContain(OUTPUT_ID);
    expect(document.body.textContent).not.toContain(SOURCE_ID);
  });

  it("does not refetch Outputs when that slice is already loaded", async () => {
    mockedSources.mockResolvedValue([]);
    const store = makeStore();
    store.dispatch(
      fetchAllOutputs.fulfilled([{ id: OUTPUT_ID, name: "Loaded already" } as never], "req"),
    );
    renderPage(store);
    await screen.findByText("Loaded already");
    expect(mockedOutputs).not.toHaveBeenCalled();
  });
});
