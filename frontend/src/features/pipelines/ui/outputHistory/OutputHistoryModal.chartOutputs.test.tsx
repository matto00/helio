import { StrictMode, useState } from "react";
import { fireEvent, screen, within } from "@testing-library/react";
import { renderWithStore } from "../../../../test/renderWithStore";
import * as service from "../../../panels/history/outputHistoryService";
import type { HistoryPoint, HistorySeries } from "../../../panels/history/outputHistoryService";
import type { ChartOverlay } from "../../../panels/history/chartOverlay";
import type { Output } from "../../types/output";
import { OutputHistoryModal } from "./OutputHistoryModal";
import {
  overlays,
  makeOutput,
  NEW_AT,
  OLD_AT,
  point,
  history,
} from "../../test/OutputHistoryModalFixtures";

jest.mock("../../../panels/history/outputHistoryService", () =>
  require("../../test/OutputHistoryModalMockFactories").outputHistoryServiceMock(),
);
jest.mock("../../../panels/ui/renderers/ChartRenderer", () => ({
  ChartRenderer: ({ overlay }: { overlay?: ChartOverlay | null }) => {
    overlays.push(overlay);
    return <div data-testid="history-chart">{overlay ? overlay.label : "no-overlay"}</div>;
  },
}));

const fetchHistory = jest.mocked(service.fetchOutputHistory);
const fetchRows = jest.mocked(service.fetchHistoryPointRows);

beforeAll(() => {
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
  });
});

function render(points: HistoryPoint[], output: Output = makeOutput()) {
  fetchHistory.mockResolvedValue(history(points));
  return renderWithStore(
    <OutputHistoryModal output={output} onClose={jest.fn()} readOnly={false} />,
  );
}

beforeEach(() => {
  overlays.length = 0;
  fetchHistory.mockReset();
  fetchRows.mockReset();
});

describe("OutputHistoryModal (HEL-1277)", () => {
  describe("chart Outputs", () => {
    const base: HistorySeries = {
      mode: "rows",
      x: "day",
      y: "revenue",
      agg: null,
      points: [
        ["Mon", 1],
        ["Tue", 2],
      ],
      totalPoints: 2,
      downsampled: false,
    };
    const chartOutput = makeOutput({ kind: "chart", config: { chartType: "line" } });

    it("draws the point's series with a labelled overlay from the next-older point", async () => {
      render(
        [
          point("a", NEW_AT, {}, { series: base }),
          point("b", OLD_AT, {}, { series: { ...base, points: [["Mon", 5]] } }),
        ],
        chartOutput,
      );
      const chart = await screen.findByTestId("history-chart");
      expect(chart.textContent).toMatch(/^vs /);
      expect(overlays.at(-1)?.points).toEqual([["Mon", 5]]);
    });

    it("labels the chart overlay with milliseconds for a same-second pair", async () => {
      render(
        [
          point("a", "2026-10-05T14:02:05.742Z", {}, { series: base }),
          point("b", "2026-10-05T14:02:05.318Z", {}, { series: { ...base, points: [["Mon", 5]] } }),
        ],
        chartOutput,
      );
      const chart = await screen.findByTestId("history-chart");
      expect(chart.textContent).toMatch(/^vs /);
      expect(chart.textContent).toContain("318");
    });

    it("draws no overlay when the comparison series plots a different y", async () => {
      render(
        [
          point("a", NEW_AT, {}, { series: base }),
          point("b", OLD_AT, {}, { series: { ...base, y: "cost" } }),
        ],
        chartOutput,
      );
      expect((await screen.findByTestId("history-chart")).textContent).toBe("no-overlay");
      expect(overlays.every((o) => o == null)).toBe(true);
    });

    it("draws no overlay for the oldest point", async () => {
      render([point("a", NEW_AT, {}, { series: base })], chartOutput);
      expect((await screen.findByTestId("history-chart")).textContent).toBe("no-overlay");
    });
  });

  it("never renders 'previous run' copy anywhere in the populated view", async () => {
    render([point("a", NEW_AT), point("b", OLD_AT)]);
    await screen.findByRole("slider");
    const dialog = screen.getByRole("dialog", { hidden: true });
    expect(within(dialog).queryByText(/previous run/i)).toBeNull();
    expect(document.body.textContent).not.toMatch(/previous run/i);
  });
});

// HEL-1359 -- the History view is mounted conditionally by its page (PipelineDetailPage mounts it
// while `historyOutput` is set and `open` is constantly true), so closing it unmounts the Modal
// while still open. Closing by Escape or by Close must put focus back on the History button.
describe("OutputHistoryModal focus return (HEL-1359)", () => {
  const FOCUSABLE =
    "button:not([disabled]), input:not([disabled]), [tabindex]:not([tabindex='-1'])";
  beforeEach(() => {
    // Real showModal() moves focus into the dialog; the file's default stub does not.
    HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
      this.setAttribute("open", "");
      this.querySelector<HTMLElement>(FOCUSABLE)?.focus();
    });
  });

  function Host() {
    const [open, setOpen] = useState(false);
    return (
      <>
        <button onClick={() => setOpen(true)}>History</button>
        {open && (
          <OutputHistoryModal
            output={makeOutput()}
            onClose={() => setOpen(false)}
            readOnly={false}
          />
        )}
      </>
    );
  }

  async function openFromButton(strict: boolean) {
    fetchHistory.mockResolvedValue(history([point("a", NEW_AT)]));
    renderWithStore(
      strict ? (
        <StrictMode>
          <Host />
        </StrictMode>
      ) : (
        <Host />
      ),
    );
    const button = screen.getByRole("button", { name: "History" });
    button.focus();
    fireEvent.click(button);
    await screen.findByRole("slider", { name: "Recorded runs" });
    expect(document.activeElement).not.toBe(button);
    return button;
  }

  it.each([
    ["single mount", false],
    ["StrictMode", true],
  ])("Escape returns focus to the History button (%s)", async (_label, strict) => {
    const button = await openFromButton(strict);
    fireEvent(
      screen.getByRole("dialog", { hidden: true }),
      new Event("cancel", { cancelable: true }),
    );
    expect(screen.queryByRole("dialog", { hidden: true })).toBeNull();
    expect(document.activeElement).toBe(button);
  });

  it.each([
    ["single mount", false],
    ["StrictMode", true],
  ])("Close returns focus to the History button (%s)", async (_label, strict) => {
    const button = await openFromButton(strict);
    fireEvent.click(screen.getByRole("button", { name: "Close" }));
    expect(screen.queryByRole("dialog", { hidden: true })).toBeNull();
    expect(document.activeElement).toBe(button);
  });
});
