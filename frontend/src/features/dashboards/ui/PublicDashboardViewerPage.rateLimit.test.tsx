// HEL-837: a 429 on the share viewer's panel list is a temporary, retryable state, not the "link isn't available" denial.
// Every other failure (404, 500, network) keeps the single denied state.

import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";

import * as publicDashboardService from "../services/publicDashboardService";
import { publicPanelsResult } from "../../../test/publicPanelsResult";
import { PublicDashboardViewerPage } from "./PublicDashboardViewerPage";

jest.mock("../services/publicDashboardService", () => ({
  fetchPublicDashboardPanels: jest.fn(),
}));

const fetchMock = jest.mocked(publicDashboardService.fetchPublicDashboardPanels);

function axiosFailure(status?: number) {
  return Object.assign(new Error(String(status ?? "Network Error")), {
    isAxiosError: true,
    ...(status === undefined ? {} : { response: { status, data: {} } }),
  });
}

function renderViewer() {
  return render(
    <MemoryRouter initialEntries={["/dashboards/dash-1/panels?token=t1"]}>
      <Routes>
        <Route path="/dashboards/:dashboardId/panels" element={<PublicDashboardViewerPage />} />
      </Routes>
    </MemoryRouter>,
  );
}

beforeEach(() => fetchMock.mockReset());

describe("PublicDashboardViewerPage rate limiting", () => {
  it("shows a temporary state on a 429 and loads the dashboard when 'Try again' succeeds", async () => {
    fetchMock.mockRejectedValueOnce(axiosFailure(429));
    fetchMock.mockResolvedValueOnce(
      publicPanelsResult([
        { id: "p1", title: "Revenue", type: "text", config: { content: "Quarterly" } } as never,
      ]),
    );
    renderViewer();

    expect(await screen.findByText("Too many requests right now")).toBeInTheDocument();
    expect(screen.queryByText("This link isn't available")).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "Try again" }));

    await waitFor(() => expect(screen.getByText("Revenue")).toBeInTheDocument());
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });

  it.each([
    ["a 404", axiosFailure(404)],
    ["a 500", axiosFailure(500)],
    ["a network error", axiosFailure()],
  ])("keeps the single denied state on %s", async (_label, failure) => {
    fetchMock.mockRejectedValue(failure);
    renderViewer();

    expect(await screen.findByText("This link isn't available")).toBeInTheDocument();
    expect(screen.queryByText("Too many requests right now")).not.toBeInTheDocument();
  });
});
