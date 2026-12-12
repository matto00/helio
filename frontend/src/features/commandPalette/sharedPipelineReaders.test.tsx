// HEL-2077: the pipeline list now carries pipelines shared with the user. The command palette's readers (search, recents,
// the recent-visits observer and its prune listener) keep seeing only the pipelines the user OWNS, as before.
import { configureStore, createListenerMiddleware } from "@reduxjs/toolkit";
import { act, render, renderHook, screen } from "@testing-library/react";
import { Provider } from "react-redux";
import { MemoryRouter } from "react-router-dom";
import type { PropsWithChildren } from "react";

import { authReducer } from "../auth/state/authSlice";
import { dashboardsReducer } from "../dashboards/state/dashboardsSlice";
import { outputsReducer } from "../pipelines/state/outputsSlice";
import { pipelinesReducer } from "../pipelines/state/pipelinesSlice";
import { sourcesReducer } from "../sources/state/sourcesSlice";
import { CommandPaletteProvider } from "./CommandPaletteProvider";
import { useSetCommandQuery } from "./hooks";
import { createRecentHistoryStore, recentHistoryStore } from "./model/recentHistoryStore";
import { RecentVisitsRouteObserver } from "./RecentVisitsRouteObserver";
import { addRecentVisitsListeners } from "./state/recentVisitsListeners";
import { useRecentPaletteActions } from "./useRecentPaletteActions";
import { useResourceSearchActions } from "./useResourceSearchActions";

const pipeline = (id: string, name: string, accessRole: "owner" | "viewer", ownerId: string) => ({
  id,
  name,
  accessRole,
  ownerId,
  roots: [],
  lastRunStatus: null,
  lastRunAt: null,
  lastRunRowCount: null,
});

function buildStore() {
  return configureStore({
    reducer: {
      auth: authReducer,
      dashboards: dashboardsReducer,
      sources: sourcesReducer,
      pipelines: pipelinesReducer,
      outputs: outputsReducer,
    },
    preloadedState: {
      auth: { status: "authenticated", currentUser: { id: "me" } } as never,
      pipelines: {
        ...pipelinesReducer(undefined, { type: "@@INIT" }),
        status: "succeeded" as const,
        items: [
          pipeline("own", "Zeta mine", "owner", "me"),
          pipeline("vw", "Zeta shared", "viewer", "other"),
        ],
      },
    },
  });
}

function wrapperFor(store: ReturnType<typeof buildStore>) {
  return function Wrapper({ children }: PropsWithChildren) {
    return (
      <Provider store={store}>
        <MemoryRouter>
          <CommandPaletteProvider>{children}</CommandPaletteProvider>
        </MemoryRouter>
      </Provider>
    );
  };
}

describe("shared pipelines in the command palette readers", () => {
  beforeEach(() => {
    jest.useFakeTimers();
    window.localStorage.clear();
  });
  afterEach(() => {
    jest.useRealTimers();
    for (const entry of recentHistoryStore.getEntries()) {
      recentHistoryStore.pruneMissing(entry.kind, new Set());
    }
  });

  it("search lists only the pipelines the user owns", () => {
    const store = buildStore();
    function Harness() {
      const setQuery = useSetCommandQuery();
      const { actions } = useResourceSearchActions();
      return (
        <>
          <button onClick={() => setQuery("zeta")}>type</button>
          <ul>
            {actions.map((a) => (
              <li key={a.id}>{a.title}</li>
            ))}
          </ul>
        </>
      );
    }
    render(<Harness />, { wrapper: wrapperFor(store) });
    act(() => screen.getByText("type").click());
    act(() => {
      jest.advanceTimersByTime(300);
    });
    expect(screen.getByText("Zeta mine")).toBeInTheDocument();
    expect(screen.queryByText("Zeta shared")).not.toBeInTheDocument();
  });

  it("recents resolve a title for an owned pipeline only", () => {
    const store = buildStore();
    act(() => {
      recentHistoryStore.recordVisit("pipeline", "own");
      recentHistoryStore.recordVisit("pipeline", "vw");
    });
    const { result } = renderHook(() => useRecentPaletteActions(), { wrapper: wrapperFor(store) });
    const titles = result.current.map((a) => a.title);
    expect(titles).toContain("Zeta mine");
    expect(titles).not.toContain("Zeta shared");
  });

  it("the visit observer persists a title for an owned pipeline and none for a shared one", () => {
    const store = buildStore();
    for (const path of ["/pipelines/own", "/pipelines/vw"]) {
      render(
        <Provider store={store}>
          <MemoryRouter initialEntries={[path]}>
            <RecentVisitsRouteObserver />
          </MemoryRouter>
        </Provider>,
      );
    }
    const byId = Object.fromEntries(recentHistoryStore.getEntries().map((e) => [e.id, e]));
    expect(byId.own).toEqual(expect.objectContaining({ title: "Zeta mine" }));
    expect(byId.vw).toBeDefined();
    expect(byId.vw).not.toHaveProperty("title");
  });

  it("the prune listener keeps an owned pipeline's recent and drops a shared one's", () => {
    const listenerMiddleware = createListenerMiddleware();
    const historyStore = createRecentHistoryStore(`test.${Math.random()}`);
    historyStore.recordVisit("pipeline", "own");
    historyStore.recordVisit("pipeline", "vw");
    addRecentVisitsListeners(listenerMiddleware.startListening as never, historyStore);
    const store = configureStore({
      reducer: {
        auth: authReducer,
        dashboards: dashboardsReducer,
        sources: sourcesReducer,
        pipelines: pipelinesReducer,
      },
      preloadedState: {
        auth: { status: "authenticated", currentUser: { id: "me" } } as never,
      },
      middleware: (getDefault) => getDefault().prepend(listenerMiddleware.middleware),
    });
    store.dispatch({
      type: "pipelines/fetchPipelines/fulfilled",
      payload: [
        pipeline("own", "Zeta mine", "owner", "me"),
        pipeline("vw", "Zeta shared", "viewer", "other"),
      ],
    });
    expect(historyStore.getEntries().map((e) => e.id)).toEqual(["own"]);
  });
});
