import { configureStore } from "@reduxjs/toolkit";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";
import { Provider } from "react-redux";
import { MemoryRouter, Route, Routes } from "react-router-dom";

import { nameIndexReducers } from "../../../test/nameIndexReducers";
import { connectorsReducer } from "../../connectors/state/connectorsSlice";
import { dashboardsReducer } from "../../dashboards/state/dashboardsSlice";
import { combinedProposalsReducer } from "../state/combinedProposalsSlice";
import { applyCombinedProposal } from "../services/combinedProposalService";
import { CombinedProposalReviewPage } from "./CombinedProposalReviewPage";
import type { CombinedProposal } from "../types/combinedProposal";

jest.mock("../../pipelines/services/outputService", () => ({
  ...jest.requireActual("../../pipelines/services/outputService"),
  listAllOutputs: jest.fn().mockResolvedValue([]),
}));
jest.mock("../../sources/services/dataSourceService", () => ({
  ...jest.requireActual("../../sources/services/dataSourceService"),
  fetchSources: jest.fn().mockResolvedValue([]),
}));
jest.mock("../services/combinedProposalService", () => ({
  applyCombinedProposal: jest.fn(),
}));

jest.mock("../../connectors/services/connectorEntityService", () => ({
  fetchConnectors: jest.fn().mockResolvedValue([]),
}));

const mockedApply = jest.mocked(applyCombinedProposal);

beforeAll(() => {
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.open = true;
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.open = false;
  });
});

const appearance = {
  background: "#20232f",
  gridBackground: "#263040",
  canvas: {
    kind: "gradient" as const,
    stops: ["#9ca3af", "#a1a1aa"],
    direction: "radial" as const,
  },
};

function proposal(withAppearance: boolean): CombinedProposal {
  return {
    pipeline: {
      pipelineName: "Sales pipeline",
      roots: [{ type: "static", name: "Demo source", config: {} }],
      steps: [],
      outputs: [{ kind: "table", name: "SalesMetrics" }],
    },
    dashboard: {
      dashboardName: "Sales overview",
      panels: [{ title: "Total", type: "output", outputId: "$pipelineOutput" }],
      ...(withAppearance ? { appearance } : {}),
    },
  };
}

function renderPage(p: CombinedProposal) {
  const store = configureStore({
    reducer: {
      ...nameIndexReducers,
      combinedProposals: combinedProposalsReducer,
      dashboards: dashboardsReducer,
      connectors: connectorsReducer,
    },
  });
  render(
    <Provider store={store}>
      <MemoryRouter
        initialEntries={[{ pathname: "/combined-proposals/review", state: { proposal: p } }]}
      >
        <Routes>
          <Route path="/combined-proposals/review" element={<CombinedProposalReviewPage />} />
          <Route path="/dashboards" element={<div>dashboards</div>} />
        </Routes>
      </MemoryRouter>
    </Provider>,
  );
}

beforeEach(() => {
  jest.clearAllMocks();
  mockedApply.mockRejectedValue(new Error("stop after the call is captured"));
});

describe("CombinedProposalReviewPage forwards the dashboard appearance (HEL-2084)", () => {
  it("accept applies a proposal whose dashboard appearance is byte-equal", async () => {
    renderPage(proposal(true));
    fireEvent.click(await screen.findByRole("button", { name: /accept & create/i }));
    await waitFor(() => expect(mockedApply).toHaveBeenCalledTimes(1));
    const sent = mockedApply.mock.calls[0]?.[0] as CombinedProposal;
    expect(sent.dashboard.appearance).toEqual(appearance);
    expect(JSON.stringify(sent.dashboard.appearance)).toBe(JSON.stringify(appearance));
  });

  it("sends no appearance key when the dashboard half has none", async () => {
    renderPage(proposal(false));
    fireEvent.click(await screen.findByRole("button", { name: /accept & create/i }));
    await waitFor(() => expect(mockedApply).toHaveBeenCalledTimes(1));
    const sent = mockedApply.mock.calls[0]?.[0] as CombinedProposal;
    expect("appearance" in sent.dashboard).toBe(false);
  });
});
