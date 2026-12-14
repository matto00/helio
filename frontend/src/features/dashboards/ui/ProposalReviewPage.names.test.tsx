// HEL-2042 D2a/D2b: on the real hand-off path (router state) the page loads the workspace's Outputs once, names bound
// Outputs, and never claims "not found" before that list has loaded.
import { configureStore } from "@reduxjs/toolkit";
import { act, render, screen, waitFor } from "@testing-library/react";
import { Provider } from "react-redux";
import { MemoryRouter, Route, Routes } from "react-router-dom";

import { connectorsReducer } from "../../connectors/state/connectorsSlice";
import { listAllOutputs } from "../../pipelines/services/outputService";
import { fetchAllOutputs, outputsReducer } from "../../pipelines/state/outputsSlice";
import { pipelinesReducer } from "../../pipelines/state/pipelinesSlice";
import { sourcesReducer } from "../../sources/state/sourcesSlice";
import { dashboardsReducer } from "../state/dashboardsSlice";
import { ProposalReviewPage } from "./ProposalReviewPage";
import type { DashboardProposal } from "../types/proposal";

jest.mock("../../pipelines/services/outputService", () => ({
  ...jest.requireActual("../../pipelines/services/outputService"),
  listAllOutputs: jest.fn(),
}));
jest.mock("../services/outputsService", () => ({ fetchOutputs: jest.fn() }));
jest.mock("../services/authoringService", () => ({ postAuthoringOutcome: jest.fn() }));

const mockedList = jest.mocked(listAllOutputs);

const OUTPUT_ID = "0b6f7a3e-1c2d-4e5f-8a9b-0c1d2e3f4a5b";
const proposal: DashboardProposal = {
  dashboardName: "Sales overview",
  panels: [{ title: "Revenue", type: "output", outputId: OUTPUT_ID }],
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
      dashboards: dashboardsReducer,
      outputs: outputsReducer,
      pipelines: pipelinesReducer,
      sources: sourcesReducer,
      connectors: connectorsReducer,
    },
  });
}

function renderPage(store = makeStore()) {
  render(
    <Provider store={store}>
      <MemoryRouter initialEntries={[{ pathname: "/proposals/review", state: { proposal } }]}>
        <Routes>
          <Route path="/proposals/review" element={<ProposalReviewPage />} />
        </Routes>
      </MemoryRouter>
    </Provider>,
  );
  return store;
}

beforeEach(() => {
  jest.clearAllMocks();
});

describe("ProposalReviewPage names bound Outputs on the real path", () => {
  it("loads the Outputs once, names the bound Output and never prints its id", async () => {
    mockedList.mockResolvedValue([{ id: OUTPUT_ID, name: "Revenue by month" } as never]);
    renderPage();
    await screen.findByText("Revenue by month");
    expect(mockedList).toHaveBeenCalledTimes(1);
    expect(screen.queryByText(/not found/i)).not.toBeInTheDocument();
    expect(document.body.textContent).not.toContain(OUTPUT_ID);
  });

  it("shows no 'not found' claim while the Outputs are still loading", async () => {
    let resolve: (v: never[]) => void = () => {};
    mockedList.mockReturnValue(new Promise<never[]>((r) => (resolve = r)));
    renderPage();
    expect(screen.queryByText(/not found/i)).not.toBeInTheDocument();
    expect(screen.getByText("Loading…")).toBeInTheDocument();
    await act(async () => resolve([]));
    await waitFor(() => expect(screen.getByText(/Bound Output not found/i)).toBeInTheDocument());
  });

  it("does not refetch when the Outputs slice is already loaded", async () => {
    const store = makeStore();
    store.dispatch(
      fetchAllOutputs.fulfilled([{ id: OUTPUT_ID, name: "Loaded already" } as never], "req"),
    );
    renderPage(store);
    await screen.findByText("Loaded already");
    expect(mockedList).not.toHaveBeenCalled();
  });

  it("shows 'an existing Output' and no claim when the load failed", async () => {
    mockedList.mockRejectedValue(new Error("boom"));
    renderPage();
    await screen.findByText("an existing Output");
    expect(screen.queryByText(/not found/i)).not.toBeInTheDocument();
    expect(document.body.textContent).not.toContain(OUTPUT_ID);
  });
});
