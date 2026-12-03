import { makeDividerPanel, makeOutputPanel } from "../../../test/panelFixtures";

export const panelBaseFields = {
  id: "p1",
  dashboardId: "d1",
  title: "Revenue",
  appearance: { background: "transparent", color: "inherit", transparency: 0 },
  meta: {
    createdBy: "system",
    createdAt: "2026-03-14T00:00:00Z",
    lastUpdated: "2026-03-14T00:00:00Z",
  },
};

export const testPanel = makeOutputPanel({ ...panelBaseFields, config: { outputId: "output-1" } });

export const dividerTestPanel = makeDividerPanel({
  ...panelBaseFields,
  config: { orientation: "horizontal", weight: 1, color: "#cccccc" },
});
