// HEL-1905: an Output the draft deleted is never shown by the live Output column, at the next render and with no wait for
// the idle coalescing (a quiet moment). Every assertion is synchronous with fake timers and NO timer advance: a retrying
// assertion would pass on a coalesced view that merely caught up later, which is exactly the defect.

import { fireEvent, screen } from "@testing-library/react";

import { renderWithStore } from "../../../../test/renderWithStore";
import { makeHistory } from "../../../panels/history/historyFixtures";
import { resetHistoryCache } from "../../../panels/history/outputHistoryCache";
import * as historyService from "../../../panels/history/outputHistoryService";
import { clearSavedOutputRows } from "../../hooks/useSavedOutputRows";
import { columnParts, makeOutput, PickHolder } from "./liveOutputTestHarness";

jest.mock("../../../panels/history/outputHistoryService", () => ({
  fetchOutputHistory: jest.fn(),
  fetchPublicOutputHistory: jest.fn(),
}));
jest.mock("../../services/outputService", () => ({ getOutputRows: jest.fn() }));
jest.mock("../../hooks/useLiveSampleState", () => ({ useLiveSampleState: () => "ready" }));

const X = makeOutput({ id: "ox", name: "Revenue", nodeStepId: "s1" });
const Y = makeOutput({ id: "oy", name: "Costs", nodeStepId: "s2" });
const Z = makeOutput({ id: "oz", name: "Weekly summary", nodeStepId: "s2" });
const column = (outputs = [X, Y, Z], selectedStepId: string | null = "s1") => (
  <PickHolder {...columnParts(outputs, selectedStepId)} />
);
const picker = () => screen.getByRole("combobox", { name: "Displayed Output" });
const optionNames = () => {
  fireEvent.click(picker());
  return screen.getAllByRole("option").map((o) => o.textContent);
};

beforeEach(() => {
  resetHistoryCache();
  clearSavedOutputRows();
  jest.mocked(historyService.fetchOutputHistory).mockResolvedValue(makeHistory({ compare: null }));
  jest.useFakeTimers();
});
afterEach(() => jest.useRealTimers());

describe("LiveOutputColumn: a deleted Output is never displayed (HEL-1905)", () => {
  it("drops the displayed Output from the picker and the render on the render after the draft deletes it", () => {
    const { rerender } = renderWithStore(column());
    expect(picker()).toHaveTextContent("Revenue");
    rerender(column([Y, Z]));
    // No timer advance, no waitFor: this is the very next render.
    expect(picker()).not.toHaveTextContent("Revenue");
    expect(screen.queryByText("Revenue")).not.toBeInTheDocument();
    expect(picker()).toHaveTextContent("Costs");
    expect(optionNames()).toEqual(["Costs", "Weekly summary"]);
  });

  it("drops a deleted Output the column is not displaying from the picker options at once", () => {
    const { rerender } = renderWithStore(column());
    rerender(column([X, Y]));
    expect(optionNames()).toEqual(["Revenue", "Costs"]);
  });

  it("shows no Output of the deleted one after the last Output is deleted", () => {
    const { rerender } = renderWithStore(column([X]));
    expect(screen.getByText("Revenue")).toBeInTheDocument(); // one Output: its name, no picker
    rerender(column([]));
    expect(screen.queryByText("Revenue")).not.toBeInTheDocument();
  });
});
