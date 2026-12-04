import { screen } from "@testing-library/react";
import { useShareDialog } from "../../features/dashboards/state/shareDialogContext";
import type { DashboardMeta } from "../../features/panels/state/dashboardMeta";
import type { DashboardLayout } from "../../features/dashboards/types/dashboard";
import { makeTextPanel } from "../../test/panelFixtures";

export const baseMeta: DashboardMeta = {
  panelCount: 3,
  refreshState: "unknown",
  refreshedAt: null,
  refreshIntent: null,
  sources: [],
  moreSources: 0,
};

export const layoutA: DashboardLayout = {
  lg: [
    { panelId: "a", x: 0, y: 0, w: 6, h: 4 },
    { panelId: "b", x: 0, y: 10, w: 6, h: 4 },
  ],
  md: [],
  sm: [],
  xs: [],
};

export const panels = ["a", "b"].map((id) => makeTextPanel({ id, dashboardId: "d1" }));

export function ShareProbe() {
  const share = useShareDialog();
  return (
    <>
      <output data-testid="share-target">{share.target?.dashboardName ?? ""}</output>
      <button type="button" data-testid="close-share" onClick={share.close} />
    </>
  );
}
export const editToggle = () => screen.getByRole("button", { name: /^(Edit layout|Done)$/ });
