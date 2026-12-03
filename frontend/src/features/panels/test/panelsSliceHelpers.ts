import { makeOutputPanel } from "../../../test/panelFixtures";
import type { OutputPanel } from "../types/panel";

export const defaultMeta = {
  createdBy: "system",
  createdAt: "2026-03-14T00:00:00Z",
  lastUpdated: "2026-03-14T00:00:00Z",
};

export const basePanel: OutputPanel = makeOutputPanel({
  id: "panel-1",
  dashboardId: "dashboard-1",
  title: "Latency",
  meta: defaultMeta,
  appearance: { background: "transparent", color: "inherit", transparency: 0 },
  ownerId: "system",
});
