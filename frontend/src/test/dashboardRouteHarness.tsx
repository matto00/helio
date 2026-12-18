// HEL-2185 test harness: the real dashboard routes (`/dashboards` and `/dashboards/:id`) on a REAL `BrowserRouter` over jsdom's
// history, with a real store (tab listeners included). Nothing about navigation is mocked: the tests read `window.location` and
// `window.history`, which is where a pick's history entry actually lands. `PanelList` is a stub; it is not what is under test.
// The pickers below are the three shapes the app's pick sites take: dispatch only (Dashboards list, title sheet, breadcrumb
// picker, tabs), dispatch THEN navigate in one handler (chip row, first run), and the palette's `useResourceNavigator`.

import { act, render, screen, waitFor } from "@testing-library/react";
import type { ReactNode } from "react";
import { Provider } from "react-redux";
import { BrowserRouter, Route, Routes, useLocation, useNavigate } from "react-router-dom";

import { useAppDispatch } from "../hooks/reduxHooks";
import { DashboardRoute } from "../features/dashboards/ui/DashboardRoute";
import { DashboardsIndexRoute } from "../features/dashboards/ui/DashboardsIndexRoute";
import { setSelectedDashboardId } from "../features/dashboards/state/dashboardsSlice";
import { useResourceNavigator } from "../shared/chrome/resourceNavigation";
import { dash, makeTabsStore, tab, type TabsStoreOptions } from "./tabsTestStore";

export const IDS = ["A", "B", "C"] as const;

function RouterProbe() {
  const location = useLocation();
  return (
    <p data-testid="router-path" data-state={JSON.stringify(location.state)}>
      {location.pathname}
    </p>
  );
}

function Pickers() {
  const dispatch = useAppDispatch();
  const navigate = useNavigate();
  const goTo = useResourceNavigator();
  return (
    <div>
      {IDS.map((id) => (
        <div key={id}>
          <button type="button" onClick={() => dispatch(setSelectedDashboardId(id))}>
            list {id}
          </button>
          <button
            type="button"
            onClick={() => {
              dispatch(setSelectedDashboardId(id));
              const path = `/dashboards/${id}`;
              if (window.location.pathname !== path) navigate(path);
            }}
          >
            chip {id}
          </button>
          <button type="button" onClick={() => goTo({ kind: "dashboard", id })}>
            palette {id}
          </button>
        </div>
      ))}
    </div>
  );
}

function Routed({ children }: { children?: ReactNode }) {
  return (
    <>
      <RouterProbe />
      <Pickers />
      <Routes>
        <Route path="/dashboards" element={<DashboardsIndexRoute />} />
        <Route path="/dashboards/:id" element={<DashboardRoute />} />
        <Route path="*" element={<p>elsewhere</p>} />
      </Routes>
      {children}
    </>
  );
}

export interface MountOptions extends TabsStoreOptions {
  /** the URL the app starts at */
  path: string;
  /** react-router's `location.state` of the starting entry */
  state?: unknown;
}

export function mountRoutes(options: MountOptions) {
  const { path, state, ...storeOptions } = options;
  window.history.pushState(
    state === undefined ? {} : { usr: state, key: "start", idx: 0 },
    "",
    path,
  );
  const ids = storeOptions.dashboards ?? IDS.map((id) => dash(id));
  const selected = storeOptions.selected === undefined ? "A" : storeOptions.selected;
  const harness = makeTabsStore({
    dashboards: ids,
    selected,
    tabs: selected === null ? [] : [tab(selected)],
    activeId: selected,
    ...storeOptions,
  });
  render(
    <Provider store={harness.store}>
      <BrowserRouter>
        <Routed />
      </BrowserRouter>
    </Provider>,
  );
  return { ...harness, historyStart: window.history.length };
}

export const selectedId = (h: ReturnType<typeof mountRoutes>) =>
  h.getState().dashboards.selectedDashboardId;

export async function click(name: string) {
  await act(async () => {
    screen.getByRole("button", { name }).click();
  });
}

export async function back() {
  await act(async () => {
    window.history.back();
  });
}

export async function routerShows(pathname: string) {
  await waitFor(() => expect(screen.getByTestId("router-path")).toHaveTextContent(pathname));
}

export const urlPath = () => window.location.pathname;
