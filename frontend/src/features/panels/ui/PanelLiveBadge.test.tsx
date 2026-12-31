import { act, screen } from "@testing-library/react";

import { renderWithStore } from "../../../test/renderWithStore";
import { makeOutputPanel } from "../../../test/panelFixtures";
import { getOutputById } from "../../pipelines/services/outputService";
import { useOutputMeta } from "../hooks/useOutputMeta";
import { fetchDashboardPanelStatus } from "../services/panelStatusService";
import { usePanelReadScope } from "../state/panelReadScope";
import { fetchOutputMeta } from "../state/outputMetaCache";
import { invalidatePipeline } from "../state/outputFreshness";
import { resetPanelStatusStoreForTests } from "../state/panelStatusStore";
import { PanelLiveBadge } from "./PanelLiveBadge";

jest.mock("../services/panelStatusService");
jest.mock("../../pipelines/services/outputService", () => ({
  ...jest.requireActual("../../pipelines/services/outputService"),
  getOutputById: jest.fn(),
}));

const outputMock = jest.mocked(getOutputById);
const statusMock = jest.mocked(fetchDashboardPanelStatus);

let n = 0;
let panel = makeOutputPanel();

const output = (live?: boolean) => ({
  id: `live-out-${n}`,
  pipelineId: `live-pipe-${n}`,
  ownerId: "u1",
  name: "Out",
  kind: "table",
  config: {},
  schema: [],
  createdAt: "",
  updatedAt: "",
  ...(live === undefined ? {} : { live }),
});

const status = (live: boolean) => ({
  items: [
    {
      panelId: panel.id,
      lastRunAt: null,
      runStatus: null,
      dataUpdatedAt: null,
      invalid: false,
      live,
    },
  ],
  sources: [],
});

beforeEach(() => {
  jest.clearAllMocks();
  resetPanelStatusStoreForTests();
  n += 1;
  panel = makeOutputPanel({
    id: `live-p${n}`,
    dashboardId: "d1",
    config: { outputId: `live-out-${n}` },
  });
});

/** The badge makes no Output read of its own; on a card the panel body does, which this stands in for. */
function BadgeBesideBody() {
  const scope = usePanelReadScope(panel);
  useOutputMeta(scope.kind === "output" ? `live-out-${n}` : null);
  return <PanelLiveBadge panel={panel} />;
}

async function renderBadge(role: "owner" | "viewer" | "editor") {
  renderWithStore(<BadgeBesideBody />, {
    dashboards: { items: [{ id: "d1", name: "D", accessRole: role }] },
  });
  await act(async () => {
    await Promise.resolve();
  });
}

describe("PanelLiveBadge", () => {
  it("shows the owner Live from the Output metadata, without reading panel status", async () => {
    outputMock.mockResolvedValue(output(true));
    await renderBadge("owner");
    expect(await screen.findByText("Live")).toBeInTheDocument();
    expect(statusMock).not.toHaveBeenCalled();
  });

  it.each(["viewer", "editor"] as const)(
    "shows a %s of the dashboard Live from panel status, without an Output read",
    async (role) => {
      statusMock.mockResolvedValue(status(true));
      await renderBadge(role);
      expect(await screen.findByText("Live")).toBeInTheDocument();
      expect(outputMock).not.toHaveBeenCalled();
    },
  );

  it("shows nothing when the metadata does not say live", async () => {
    outputMock.mockResolvedValue(output());
    await renderBadge("owner");
    expect(screen.queryByText("Live")).not.toBeInTheDocument();
  });

  it("shows nothing when panel status says not live", async () => {
    statusMock.mockResolvedValue(status(false));
    await renderBadge("viewer");
    expect(screen.queryByText("Live")).not.toBeInTheDocument();
  });

  it("follows the next metadata read while it stays mounted", async () => {
    outputMock.mockResolvedValue(output(true));
    await renderBadge("owner");
    expect(await screen.findByText("Live")).toBeInTheDocument();

    outputMock.mockResolvedValue(output(false));
    await act(async () => {
      invalidatePipeline(`live-pipe-${n}`);
      await fetchOutputMeta(`live-out-${n}`);
    });
    expect(screen.queryByText("Live")).not.toBeInTheDocument();
  });
});
