import { act, render, screen } from "@testing-library/react";

import { useDashboardMeta } from "../../features/panels/hooks/useDashboardMeta";
import { noteRefused, resetUpdatesDelayed } from "../../services/updatesDelayed";
import { makeOutputPanel } from "../../test/panelFixtures";
import { renderWithStore } from "../../test/renderWithStore";
import { baseMeta } from "../test/DashboardRefreshLineFixtures";
import { DashboardMetaFacts } from "./DashboardMetaFacts";
import { DashboardRefreshLine } from "./DashboardRefreshLine";

// HEL-2276 D11: the hint must not depend on a read having succeeded, so it shows with no refresh fact held.

jest.mock("../../features/panels/services/panelStatusService", () =>
  require("../test/DashboardRefreshLineMockFactories").panelStatusServiceMock(),
);
jest.mock("../../features/panels/hooks/useDashboardMeta", () =>
  require("../test/DashboardRefreshLineMockFactories").useDashboardMetaMock(),
);

beforeEach(() => {
  jest.useFakeTimers();
  jest.mocked(useDashboardMeta).mockReturnValue(baseMeta); // refresh state unknown: no fact
});

afterEach(() => {
  resetUpdatesDelayed();
  jest.useRealTimers();
});

const delay = () =>
  act(() => {
    noteRefused("reads");
    jest.advanceTimersByTime(3_000);
  });

it.each([
  ["with room for every fact", false],
  ["at the panel-count-only tier", true],
])("the desktop meta row shows it %s", (_, countOnly) => {
  render(
    <DashboardMetaFacts
      meta={baseMeta}
      countOnly={countOnly}
      showSaveState={false}
      onSaveNow={() => undefined}
    />,
  );
  expect(screen.getByRole("status")).toBeEmptyDOMElement();
  delay();
  expect(screen.getByRole("status")).toHaveTextContent("Updates delayed");
});

it("the phone line shows it in the reserved slot, outside anything hidden from a screen reader", () => {
  renderWithStore(
    <DashboardRefreshLine />,
    {
      dashboards: { items: [{ id: "d1", name: "Ops" }], selectedDashboardId: "d1" },
      panels: {
        items: [makeOutputPanel({ id: "p1", dashboardId: "d1", config: { outputId: "o1" } })],
        loadedDashboardId: "d1",
        status: "succeeded",
      },
    } as never,
    "/dashboards",
  );
  delay();
  const words = screen.getByText("Updates delayed");
  expect(words).toHaveAttribute("role", "status");
  expect(words.closest('[aria-hidden="true"]')).toBeNull();
});
