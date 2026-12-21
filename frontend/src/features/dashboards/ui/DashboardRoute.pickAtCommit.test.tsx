// HEL-2206: a pick made at the moment the route id's page has committed must not be undone by the route's own write.
// The race window is the gap between the commit of `/dashboards/<id>` and the flush of `DashboardRoute`'s passive select-on-id
// effect. RTL's `act` hides it (it flushes everything), so the pick is fired outside `act` (`IS_REACT_ACT_ENVIRONMENT = false`)
// from a MutationObserver microtask, which runs right after the commit: the same order as the CI trace of main run 50773124978.

import { screen } from "@testing-library/react";

import { mountRoutes, selectedId, urlPath } from "../../../test/dashboardRouteHarness";
import { tab } from "../../../test/tabsTestStore";
import { setSelectedDashboardId } from "../state/dashboardsSlice";
import { activateTab } from "../tabs/dashboardTabsSlice";

jest.mock("../../panels/ui/PanelList", () => ({ PanelList: () => <p>panel list</p> }));
jest.mock("../tabs/dashboardChangesService", () => ({
  fetchDashboardChanges: jest
    .fn()
    .mockResolvedValue({ serverNow: new Date().toISOString(), items: [] }),
}));
jest.mock("../../auth/services/authService", () => ({
  patchShellPreferencesRequest: jest.fn().mockResolvedValue(undefined),
}));
jest.mock("../../panels/services/panelService", () => ({ fetchPanels: jest.fn() }));

const env = globalThis as unknown as { IS_REACT_ACT_ENVIRONMENT: boolean };
const sleep = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms));

afterEach(() => {
  env.IS_REACT_ACT_ENVIRONMENT = true;
  window.history.pushState({}, "", "/");
});

type Picker = "list" | "chip" | "palette" | "tab";
type Mode = "bare" | "second";

// "list" is the shape of the Dashboards list, the title sheet and the breadcrumb picker (dispatch only); "chip" dispatches
// then navigates; "palette" navigates through useResourceNavigator; "tab" activates a tab through the real tab listener.
const PICKERS: Picker[] = ["list", "chip", "palette", "tab"];

async function pickAtCommit(mode: Mode, how: Picker) {
  env.IS_REACT_ACT_ENVIRONMENT = false;
  const errors = jest.spyOn(console, "error").mockImplementation(() => undefined);
  const h = mountRoutes({
    path: mode === "bare" ? "/dashboards" : "/dashboards/A",
    selected: mode === "bare" ? null : "A",
    tabs: [tab("A"), tab("B"), tab("C")],
  });
  const seen: string[] = [String(selectedId(h))];
  let last = seen[0];
  h.store.subscribe(() => {
    const value = String(selectedId(h));
    if (value === last) return;
    last = value;
    seen.push(value);
  });
  const routed = mode === "bare" ? "/dashboards/A" : "/dashboards/B";
  let fired = 0;
  const observer = new MutationObserver(() => {
    const path = document.querySelector("[data-testid=router-path]")?.textContent;
    if (fired || path !== routed) return;
    fired++;
    seen.push("pick");
    if (how === "tab") h.dispatch(activateTab("C"));
    else screen.getByRole("button", { name: `${how} C` }).click();
  });
  await sleep(50);
  observer.observe(document.body, { subtree: true, childList: true, characterData: true });
  // bare: the selection of A makes the bare URL name A (replace). second: the first pick, B, pushes /dashboards/B.
  if (mode === "bare") h.dispatch(setSelectedDashboardId("A"));
  else screen.getByRole("button", { name: "list B" }).click();
  await sleep(300);
  observer.disconnect();
  const result = {
    fired,
    seen: seen.join(">"),
    finalSelection: selectedId(h),
    finalUrl: urlPath(),
    entries: window.history.length - h.historyStart,
  };
  window.history.back();
  await sleep(150);
  const afterBack = { selection: selectedId(h), url: urlPath() };
  errors.mockRestore();
  return { result, afterBack };
}

describe("a pick made at the commit of the routed dashboard (HEL-2206)", () => {
  it.each(PICKERS)(
    "bare /dashboards redirected to A, then a %s pick of C: C stays",
    async (how) => {
      const { result, afterBack } = await pickAtCommit("bare", how);
      expect(result).toEqual({
        fired: 1,
        seen: "null>A>pick>C",
        finalSelection: "C",
        finalUrl: "/dashboards/C",
        entries: 1,
      });
      expect(afterBack).toEqual({ selection: "A", url: "/dashboards/A" });
    },
  );

  it.each(PICKERS)(
    "a pick of B, then a %s pick of C at B's commit: C stays, B does not return",
    async (how) => {
      const { result, afterBack } = await pickAtCommit("second", how);
      expect(result).toEqual({
        fired: 1,
        seen: "A>B>pick>C",
        finalSelection: "C",
        finalUrl: "/dashboards/C",
        entries: 2,
      });
      expect(afterBack).toEqual({ selection: "B", url: "/dashboards/B" });
    },
  );
});
