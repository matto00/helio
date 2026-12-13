// HEL-2094 (reverses HEL-2077's owned-only palette readers): the command palette's search, its Recent section, the
// recent-visits observer and the prune listener include pipelines shared with the user, marked "Shared", but ONLY from
// the current palette open's fresh read of the pipeline list. Onboarding and the Output picker stay owned-only
// (`selectOwnedPipelines`, pinned in `pipelineListAccess.test.ts`).
import { configureStore, createListenerMiddleware } from "@reduxjs/toolkit";
import { act, render, renderHook, screen } from "@testing-library/react";
import { Provider } from "react-redux";
import { MemoryRouter } from "react-router-dom";
import type { PropsWithChildren } from "react";

import { authReducer } from "../auth/state/authSlice";
import { dashboardsReducer } from "../dashboards/state/dashboardsSlice";
import { outputsReducer } from "../pipelines/state/outputsSlice";
import { pipelinesReducer, refreshPipelineList } from "../pipelines/state/pipelinesSlice";
import { sourcesReducer } from "../sources/state/sourcesSlice";
import { CommandPaletteProvider } from "./CommandPaletteProvider";
import { useSetCommandQuery } from "./hooks";
import { createRecentHistoryStore, recentHistoryStore } from "./model/recentHistoryStore";
import { RecentVisitsRouteObserver } from "./RecentVisitsRouteObserver";
import { addRecentVisitsListeners } from "./state/recentVisitsListeners";
import { useRecentPaletteActions } from "./useRecentPaletteActions";
import { useResourceSearchActions } from "./useResourceSearchActions";

type Role = "owner" | "viewer" | "editor";
const pipeline = (id: string, name: string, accessRole: Role, ownerId: string) => ({
  id,
  name,
  accessRole,
  ownerId,
  roots: [],
  lastRunStatus: null,
  lastRunAt: null,
  lastRunRowCount: null,
});

const OWN = pipeline("own", "Zeta mine", "owner", "me");
const VIEWER = pipeline("vw", "Zeta viewer", "viewer", "other");
const EDITOR = pipeline("ed", "Zeta editor", "editor", "other");

function buildStore(items = [OWN, VIEWER, EDITOR]) {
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
      // Every other kind is loaded, so `isIndexing` here is decided by the pipelines' open read alone.
      dashboards: {
        ...dashboardsReducer(undefined, { type: "@@INIT" }),
        status: "succeeded" as const,
      },
      sources: { ...sourcesReducer(undefined, { type: "@@INIT" }), status: "succeeded" as const },
      outputs: {
        ...outputsReducer(undefined, { type: "@@INIT" }),
        allStatus: "succeeded" as const,
      },
      pipelines: {
        ...pipelinesReducer(undefined, { type: "@@INIT" }),
        status: "succeeded" as const,
        items,
      },
    },
  });
}
type Store = ReturnType<typeof buildStore>;

/** One palette-open read: pending, then (optionally) landing with `payload`. */
function openRead(store: Store, id: string, payload: (typeof OWN)[] | "reject") {
  act(() => {
    store.dispatch(refreshPipelineList.pending(id, undefined));
  });
  act(() => {
    store.dispatch(
      payload === "reject"
        ? refreshPipelineList.rejected(null, id, undefined, { message: "x", kind: "error" })
        : refreshPipelineList.fulfilled(payload as never, id, undefined),
    );
  });
}

function wrapperFor(store: Store) {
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

function SearchHarness() {
  const setQuery = useSetCommandQuery();
  const { actions, isIndexing } = useResourceSearchActions();
  return (
    <>
      <button onClick={() => setQuery("zeta")}>type</button>
      <span data-testid="indexing">{String(isIndexing)}</span>
      <ul>
        {actions.map((a) => (
          <li key={a.id}>{`${a.title}|${a.subtitle ?? ""}`}</li>
        ))}
      </ul>
    </>
  );
}

function typeQuery() {
  act(() => screen.getByText("type").click());
  act(() => {
    jest.advanceTimersByTime(300);
  });
}

describe("shared pipelines in the command palette readers (HEL-2094)", () => {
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

  describe("search (4.4, 4.12)", () => {
    it("lists viewer and editor pipelines marked Shared and the owned one unmarked, once the read lands", () => {
      const store = buildStore();
      render(<SearchHarness />, { wrapper: wrapperFor(store) });
      openRead(store, "r1", [OWN, VIEWER, EDITOR]);
      typeQuery();
      expect(screen.getByText("Zeta mine|")).toBeInTheDocument();
      expect(screen.getByText("Zeta viewer|Shared")).toBeInTheDocument();
      expect(screen.getByText("Zeta editor|Shared")).toBeInTheDocument();
    });

    it("shows no shared row before the open's read lands, and reports indexing meanwhile", () => {
      const store = buildStore();
      render(<SearchHarness />, { wrapper: wrapperFor(store) });
      act(() => {
        store.dispatch(refreshPipelineList.pending("r1", undefined));
      });
      typeQuery();
      expect(screen.getByText("Zeta mine|")).toBeInTheDocument();
      expect(screen.queryByText(/Zeta viewer/)).not.toBeInTheDocument();
      expect(screen.getByTestId("indexing")).toHaveTextContent("true");
      act(() => {
        store.dispatch(
          refreshPipelineList.fulfilled([OWN, VIEWER, EDITOR] as never, "r1", undefined),
        );
      });
      expect(screen.getByText("Zeta viewer|Shared")).toBeInTheDocument();
      expect(screen.getByTestId("indexing")).toHaveTextContent("false");
    });

    it("shows no shared row after the read fails", () => {
      const store = buildStore();
      render(<SearchHarness />, { wrapper: wrapperFor(store) });
      openRead(store, "r1", "reject");
      typeQuery();
      expect(screen.getByText("Zeta mine|")).toBeInTheDocument();
      expect(screen.queryByText(/Zeta viewer/)).not.toBeInTheDocument();
    });
  });

  describe("owner-only actions (4.7)", () => {
    it.each(["rename", "delete", "share", "schedule"])(
      "offers no command acting on a shared pipeline for %p",
      (word) => {
        const store = buildStore();
        function Harness() {
          const setQuery = useSetCommandQuery();
          const { actions } = useResourceSearchActions();
          return (
            <>
              <button onClick={() => setQuery(word)}>type</button>
              <ul>
                {actions.map((a) => (
                  <li key={a.id}>{`${a.id}|${a.title}|${a.subtitle ?? ""}`}</li>
                ))}
              </ul>
            </>
          );
        }
        render(<Harness />, { wrapper: wrapperFor(store) });
        openRead(store, "r1", [OWN, VIEWER, EDITOR]);
        typeQuery();
        expect(screen.queryByText(/Shared/)).not.toBeInTheDocument();
        expect(screen.queryByText(/search\.pipeline\.(vw|ed)/)).not.toBeInTheDocument();
      },
    );
  });

  describe("recents (4.5)", () => {
    it("renders a stored shared entry only when the open's read lists it, marked Shared", () => {
      const store = buildStore();
      act(() => {
        recentHistoryStore.recordVisit("pipeline", "own", "Zeta mine");
        recentHistoryStore.recordVisit("pipeline", "vw", "Zeta viewer");
      });
      const { result } = renderHook(() => useRecentPaletteActions(), {
        wrapper: wrapperFor(store),
      });
      expect(result.current.map((a) => a.title)).toEqual(["Zeta mine"]);
      openRead(store, "r1", [OWN, VIEWER]);
      const byTitle = Object.fromEntries(result.current.map((a) => [a.title, a.subtitle]));
      expect(byTitle).toEqual({ "Zeta mine": undefined, "Zeta viewer": "Shared" });
    });

    it("never renders a stored entry the read does not list (a pre-revoke visit), and uses the live name", () => {
      const store = buildStore();
      act(() => {
        recentHistoryStore.recordVisit("pipeline", "vw", "Old stored name");
        recentHistoryStore.recordVisit("pipeline", "ed", "Old editor name");
      });
      const { result } = renderHook(() => useRecentPaletteActions(), {
        wrapper: wrapperFor(store),
      });
      openRead(store, "r1", [OWN, EDITOR]);
      expect(result.current.map((a) => a.title)).toEqual(["Zeta editor"]);
    });
  });

  describe("visit observer (4.6)", () => {
    function visit(store: Store, path: string) {
      return render(
        <Provider store={store}>
          <MemoryRouter initialEntries={[path]}>
            <RecentVisitsRouteObserver />
          </MemoryRouter>
        </Provider>,
      );
    }

    it("records owned and shared pipeline visits with the live title", () => {
      const store = buildStore();
      visit(store, "/pipelines/own");
      visit(store, "/pipelines/vw");
      const byId = Object.fromEntries(recentHistoryStore.getEntries().map((e) => [e.id, e]));
      expect(byId.own).toEqual(expect.objectContaining({ title: "Zeta mine" }));
      expect(byId.vw).toEqual(expect.objectContaining({ title: "Zeta viewer" }));
    });

    it("never records an id the live list does not hold", () => {
      const store = buildStore();
      visit(store, "/pipelines/revoked");
      expect(recentHistoryStore.getEntries()).toEqual([]);
    });
  });

  describe("prune listener (4.6)", () => {
    function listenerStore() {
      const listenerMiddleware = createListenerMiddleware();
      const historyStore = createRecentHistoryStore(`test.${Math.random()}`);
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
      return { store, historyStore };
    }

    it("keeps owned and shared pipeline recents on fetchPipelines success, prunes ids the list lacks", () => {
      const { store, historyStore } = listenerStore();
      for (const id of ["own", "vw", "gone"]) historyStore.recordVisit("pipeline", id);
      store.dispatch({ type: "pipelines/fetchPipelines/fulfilled", payload: [OWN, VIEWER] });
      expect(
        historyStore
          .getEntries()
          .map((e) => e.id)
          .sort(),
      ).toEqual(["own", "vw"]);
    });

    it("a refresh omitting a stored pipeline id prunes it", () => {
      const { store, historyStore } = listenerStore();
      for (const id of ["own", "vw"]) historyStore.recordVisit("pipeline", id);
      store.dispatch(refreshPipelineList.pending("r1", undefined));
      store.dispatch(refreshPipelineList.fulfilled([OWN] as never, "r1", undefined));
      expect(historyStore.getEntries().map((e) => e.id)).toEqual(["own"]);
    });

    it("a failed refresh prunes nothing", () => {
      const { store, historyStore } = listenerStore();
      historyStore.recordVisit("pipeline", "vw");
      store.dispatch(refreshPipelineList.pending("r1", undefined));
      store.dispatch(
        refreshPipelineList.rejected(null, "r1", undefined, { message: "x", kind: "error" }),
      );
      expect(historyStore.getEntries().map((e) => e.id)).toEqual(["vw"]);
    });

    it("never prunes a pipeline created while the refresh was pending", () => {
      const { store, historyStore } = listenerStore();
      historyStore.recordVisit("pipeline", "new");
      store.dispatch(refreshPipelineList.pending("r1", undefined));
      store.dispatch({
        type: "pipelines/createPipeline/fulfilled",
        payload: pipeline("new", "New one", "owner", "me"),
      });
      store.dispatch(refreshPipelineList.fulfilled([OWN] as never, "r1", undefined));
      expect(historyStore.getEntries().map((e) => e.id)).toEqual(["new"]);
    });
  });

  it("on a revoked pipeline's page the observer does not write the pruned id back (4.6)", () => {
    const store = buildStore([OWN, VIEWER]);
    render(
      <Provider store={store}>
        <MemoryRouter initialEntries={["/pipelines/vw"]}>
          <RecentVisitsRouteObserver />
        </MemoryRouter>
      </Provider>,
    );
    expect(recentHistoryStore.getEntries().map((e) => e.id)).toEqual(["vw"]);
    // The app's prune listener is not on this store; emulate its effect (the stored id is removed), then the refresh
    // lands without the id and the observer's re-run must not write it back.
    act(() => {
      store.dispatch(refreshPipelineList.pending("r1", undefined));
      recentHistoryStore.pruneMissing("pipeline", new Set(["own"]));
      store.dispatch(refreshPipelineList.fulfilled([OWN] as never, "r1", undefined));
    });
    expect(recentHistoryStore.getEntries()).toEqual([]);
  });
});
