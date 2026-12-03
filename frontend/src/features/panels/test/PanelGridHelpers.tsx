import { makeOutputPanel } from "../../../test/panelFixtures";

export const testPanel = makeOutputPanel({
  id: "panel-1",
  dashboardId: "d1",
  title: "Revenue",
  meta: {
    createdBy: "system",
    createdAt: "2026-03-14T00:00:00Z",
    lastUpdated: "2026-03-14T00:00:00Z",
  },
  appearance: { background: "transparent", color: "inherit", transparency: 0 },
});

export const DESKTOP_WIDTH = 1280;

export const PHONE_WIDTH = 375;
