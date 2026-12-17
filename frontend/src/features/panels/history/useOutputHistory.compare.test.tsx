import { render, screen, waitFor } from "@testing-library/react";

import * as service from "./outputHistoryService";
import { resetHistoryCache } from "./outputHistoryCache";
import { makeHistory } from "./historyFixtures";
import { useOutputHistory } from "./useOutputHistory";

// HEL-2043 (cycle 9): an apply that changes an Output's `compare` re-renders the metric panel with a new expected comparison; the
// cached history was resolved for the old one, so it is read again once, and the panel then shows the new baseline.
jest.mock("./outputHistoryService", () => ({
  fetchOutputHistory: jest.fn(),
  fetchPublicOutputHistory: jest.fn(),
}));
jest.mock("../services/pipelineRunFanout", () => ({
  subscribeToPipelineTerminal: jest.fn(() => jest.fn()),
}));
const fetchAuth = jest.mocked(service.fetchOutputHistory);

function Probe({ compare }: { compare: string | null }) {
  const h = useOutputHistory("out-1", "panel-1", "pipe-1", undefined, true, compare);
  return <span data-testid="v">{h ? String(h.compare) : "none"}</span>;
}

beforeEach(() => {
  resetHistoryCache();
  fetchAuth.mockReset();
});

it("reads the history again, once, when the expected comparison changes", async () => {
  fetchAuth.mockResolvedValueOnce({ ...makeHistory(), compare: "7d" });
  const { rerender } = render(<Probe compare="7d" />);
  await waitFor(() => expect(screen.getByTestId("v")).toHaveTextContent("7d"));
  fetchAuth.mockResolvedValueOnce({ ...makeHistory(), compare: "30d" });
  rerender(<Probe compare="30d" />);
  await waitFor(() => expect(screen.getByTestId("v")).toHaveTextContent("30d"));
  expect(fetchAuth).toHaveBeenCalledTimes(2);
  rerender(<Probe compare="30d" />);
  expect(fetchAuth).toHaveBeenCalledTimes(2);
});
