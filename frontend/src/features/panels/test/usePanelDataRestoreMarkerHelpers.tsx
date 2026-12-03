// HEL-1783 D3b + skeptic-design-6 CR1-CR3: a card mounting on a shared dashboard's WARM-RESTORED window (a per-panel-scoped
// Output has no run baseline and, after a reload, no metadata at mount) reuses that window, and makes ZERO rows requests across
// its whole first mount -- before and after the scoped metadata resolves -- for a persisted default sort, a persisted column
// filter and a URL control filter. The host below mirrors `PanelCard` + `PanelCardBody`: the same three hooks wired the same way.
import { act, render } from "@testing-library/react";
import { StrictMode, useRef, type RefObject } from "react";
import { Provider } from "react-redux";
import { dash, makeTabsStore, tab } from "../../../test/tabsTestStore";
import { makeOutputPanel } from "../../../test/panelFixtures";
import { storedEntry, storedWindow } from "../../../test/warmFixtures";
import { getWarmStore } from "../../dashboards/tabs/warm/warmCache";
import { showDashboardPanels } from "../../dashboards/tabs/warm/showDashboardPanels";
import { type OutputRowsFilterOp } from "../../pipelines/services/outputService";
import { getOutputId } from "../state/panelNarrowing";
import { useAppSelector } from "../../../hooks/reduxHooks";
import { useOutputMeta } from "../hooks/useOutputMeta";
import { usePanelData } from "../hooks/usePanelData";
import { usePanelSortFilter } from "../hooks/usePanelSortFilter";
import type { Panel, PanelLastQuery } from "../types/panel";

export const ago = (ms: number) => new Date(Date.now() - ms).toISOString();

export const CAPTURED = Date.now() - 20 * 60_000;

export const TEAM_CONTROL = { id: "c1", kind: "dropdown" as const, column: "team", label: "Team" };

export const panel = makeOutputPanel({
  id: "pa1",
  dashboardId: "a",
  config: { outputId: "o1", controls: [TEAM_CONTROL] },
});

/** `PanelCard` (owns `usePanelData`) rendering `PanelCardBody` (owns `useOutputMeta` + `usePanelSortFilter`): the child's effects
 *  run BEFORE the parent's, which is what lets the child take the mount decision over when the Output metadata is already held. */
export function Body({
  panel: livePanel,
  ops,
  mountOwnership,
}: {
  panel: Panel;
  ops: OutputRowsFilterOp[];
  mountOwnership: RefObject<boolean>;
}) {
  const outputId = getOutputId(livePanel);
  const { output } = useOutputMeta(outputId);
  usePanelSortFilter(
    livePanel.id,
    livePanel.dashboardId,
    outputId,
    output,
    ops,
    null,
    mountOwnership,
  );
  return null;
}

export function Host({ ops }: { ops: OutputRowsFilterOp[] }) {
  const mountOwnership = useRef(false);
  const livePanel = useAppSelector((s) => s.panels.items.find((p) => p.id === panel.id) ?? panel);
  usePanelData(livePanel, [], null, { mountOwnership });
  return <Body panel={livePanel} ops={ops} mountOwnership={mountOwnership} />;
}

export async function restoreViaStoredCopy(window: PanelLastQuery) {
  const harness = makeTabsStore({
    dashboards: [dash("b"), { ...dash("a"), accessRole: "viewer" }],
    tabs: [tab("a", ago(60_000)), tab("b", ago(1_000))],
    activeId: "a",
    selected: "a",
    panels: { items: [], loadedDashboardId: "b" },
    changeSignals: {
      a: { dashboardId: "a", contentUpdatedAt: ago(3_600_000), dataUpdatedAt: null, outputs: [] },
    },
  });
  await getWarmStore().write(
    storedEntry({
      dashboardId: "a",
      contentCapturedAt: CAPTURED,
      lastViewedAt: Date.now() - 30_000,
      panels: [panel],
      rows: { pa1: { ...storedWindow("o1", CAPTURED + 1_000, 0), lastQuery: window } },
      readScope: "panel",
    }),
  );
  await harness.dispatch(showDashboardPanels("a"));
  expect(harness.getState().panels.loadedDashboardId).toBe("a");
  return harness;
}

export function mount(
  harness: Awaited<ReturnType<typeof restoreViaStoredCopy>>,
  ops = [] as OutputRowsFilterOp[],
  strict = false,
) {
  const tree = (
    <Provider store={harness.store as never}>
      <Host ops={ops} />
    </Provider>
  );
  return render(strict ? <StrictMode>{tree}</StrictMode> : tree);
}

export async function settle() {
  await act(async () => {
    await new Promise((r) => setTimeout(r, 0));
    await new Promise((r) => setTimeout(r, 0));
  });
}
