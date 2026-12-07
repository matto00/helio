import { readFileSync } from "fs";
import { resolve } from "path";

import { httpClient } from "../../../services/httpClient";
import { fetchPublicDashboardPanels } from "../../dashboards/services/publicDashboardService";
import { makeOutputPanel } from "../../../test/panelFixtures";
import { fetchPanels } from "../services/panelService";
import type { Panel } from "../types/panel";
import { feedingOutputIds } from "./dashboardMeta";
import { replacePanelFromServer, type PanelsState } from "./panelsSliceState";

// HEL-1863: the read-time `outputAccess` marker survives writes that keep the bound Output, a rebind drops it, the
// dashboard-level fan-out skips a removed panel, and the committed seam fixture (written by the backend spec) decodes
// through BOTH panel-list decoders.
jest.mock("../../../services/httpClient", () => ({
  httpClient: { get: jest.fn(), patch: jest.fn(), post: jest.fn(), delete: jest.fn() },
}));

const fixture = JSON.parse(
  readFileSync(
    resolve(
      __dirname,
      "../../../../../shared-test-fixtures/panel-output-access/removed-panel-list.json",
    ),
    "utf8",
  ),
) as { items: Panel[] };

function removedPanel(outputId: string): Panel {
  return {
    ...makeOutputPanel({ id: "p1", config: { outputId } }),
    outputAccess: "removed",
  } as Panel;
}

function stateWith(panel: Panel): PanelsState {
  return { items: [panel], pendingPanelUpdates: {} } as unknown as PanelsState;
}

describe("replacePanelFromServer and the removed marker", () => {
  it("carries the marker onto a write response that keeps the Output (title, appearance, layout, batch)", () => {
    const state = stateWith(removedPanel("o1"));
    replacePanelFromServer(
      state,
      makeOutputPanel({ id: "p1", title: "Renamed", config: { outputId: "o1" } }),
    );
    expect(state.items[0].title).toBe("Renamed");
    expect((state.items[0] as Panel & { outputAccess?: string }).outputAccess).toBe("removed");
  });

  it("drops the marker when the write rebinds the panel to another Output", () => {
    const state = stateWith(removedPanel("o1"));
    replacePanelFromServer(state, makeOutputPanel({ id: "p1", config: { outputId: "o2" } }));
    expect((state.items[0] as Panel & { outputAccess?: string }).outputAccess).toBeUndefined();
  });
});

describe("feedingOutputIds", () => {
  it("skips a removed panel", () => {
    expect(
      feedingOutputIds([
        removedPanel("o1"),
        makeOutputPanel({ id: "p2", config: { outputId: "o2" } }),
      ]),
    ).toEqual(["o2"]);
  });
});

describe("the removed-panel-list seam fixture", () => {
  const removedInFixture = () =>
    fixture.items.filter((p) => (p as { outputAccess?: string }).outputAccess === "removed");

  it("has exactly one removed panel and decodes through the authenticated list decoder", async () => {
    jest.mocked(httpClient.get).mockResolvedValueOnce({ data: fixture });
    const panels = await fetchPanels("d");
    expect(panels).toHaveLength(fixture.items.length);
    expect(removedInFixture()).toHaveLength(1);
    expect(
      (panels.find((p) => p.id === removedInFixture()[0].id) as Panel & { outputAccess?: string })
        .outputAccess,
    ).toBe("removed");
    expect(feedingOutputIds(panels)).toHaveLength(1);
  });

  it("decodes through the public list decoder", async () => {
    jest.mocked(httpClient.get).mockResolvedValueOnce({ data: fixture });
    const { panels } = await fetchPublicDashboardPanels("d", "tok");
    expect(
      panels.filter((p) => (p as Panel & { outputAccess?: string }).outputAccess === "removed"),
    ).toHaveLength(1);
  });
});
