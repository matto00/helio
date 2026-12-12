import { configureStore } from "@reduxjs/toolkit";
import { act, render, waitFor } from "@testing-library/react";
import { useEffect } from "react";
import { Provider } from "react-redux";

import { dashboardFoldersReducer } from "../../features/dashboards/state/dashboardFoldersSlice";
import { resourceFoldersReducer } from "../../features/folders/state/resourceFoldersSlice";
import { PHONE_SHELL_QUERY } from "../../app/shell/useIsPhoneShell";
import type { MobileNavSheetFolderModel } from "./mobileNavSheetTypes";
import type { PickerId } from "./sections";
import { usePickerFolders } from "./usePickerFolders";
import type { PickerSelectionItem } from "./usePickerSelection";

// HEL-2078: the phone sheet's folder model. Folder data is requested only at phone width and only for the current
// section's kind, the model is built from the caller's own folders (a grantee's shared pipeline filed only by its owner
// is unfiled), and a toggle saves through the same thunk the side list uses and reports a failed save.

const mockFetchResource = jest.fn();
const mockUpdateResource = jest.fn();
const mockFetchDashboard = jest.fn();
const mockUpdateDashboard = jest.fn();

jest.mock("../../features/folders/services/resourceFolderService", () => ({
  fetchResourceFolders: (...args: unknown[]) => mockFetchResource(...args),
  updateResourceFolder: (...args: unknown[]) => mockUpdateResource(...args),
}));
jest.mock("../../features/dashboards/services/dashboardFolderService", () => ({
  fetchDashboardFolders: (...args: unknown[]) => mockFetchDashboard(...args),
  updateDashboardFolder: (...args: unknown[]) => mockUpdateDashboard(...args),
}));

function setPhone(phone: boolean) {
  window.matchMedia = jest.fn().mockImplementation((query: string) => ({
    matches: phone && query === PHONE_SHELL_QUERY,
    media: query,
    addEventListener: jest.fn(),
    removeEventListener: jest.fn(),
  })) as unknown as typeof window.matchMedia;
}

const folder = (id: string, name: string, collapsed = false) => ({
  id,
  name,
  collapsed,
  createdAt: "2026-12-01T00:00:00Z",
});

type Preloaded = {
  dashboardFolders?: Partial<ReturnType<typeof dashboardFoldersReducer>>;
  resourceFolders?: {
    source?: Partial<ReturnType<typeof resourceFoldersReducer>["source"]>;
    pipeline?: Partial<ReturnType<typeof resourceFoldersReducer>["pipeline"]>;
  };
};

function makeStore(preloaded: Preloaded = {}) {
  const base = resourceFoldersReducer(undefined, { type: "@@init" });
  return configureStore({
    reducer: { dashboardFolders: dashboardFoldersReducer, resourceFolders: resourceFoldersReducer },
    preloadedState: {
      dashboardFolders: {
        ...dashboardFoldersReducer(undefined, { type: "@@init" }),
        ...preloaded.dashboardFolders,
      },
      resourceFolders: {
        ...base,
        source: { ...base.source, ...preloaded.resourceFolders?.source },
        pipeline: { ...base.pipeline, ...preloaded.resourceFolders?.pipeline },
      },
    },
  });
}

const latest: { current: MobileNavSheetFolderModel | undefined } = { current: undefined };

function Probe({ pickerId, items }: { pickerId: PickerId; items: PickerSelectionItem[] }) {
  const model = usePickerFolders(pickerId, items);
  useEffect(() => {
    latest.current = model;
  });
  return null;
}

function mount(
  store: ReturnType<typeof makeStore>,
  pickerId: PickerId,
  items: PickerSelectionItem[],
) {
  return render(
    <Provider store={store}>
      <Probe pickerId={pickerId} items={items} />
    </Provider>,
  );
}

const item = (id: string, name: string, isActive = false): PickerSelectionItem => ({
  id,
  name,
  isActive,
});

beforeEach(() => {
  latest.current = undefined;
  mockFetchResource.mockReset().mockReturnValue(new Promise(() => undefined));
  mockUpdateResource.mockReset().mockResolvedValue(undefined);
  mockFetchDashboard.mockReset().mockReturnValue(new Promise(() => undefined));
  mockUpdateDashboard.mockReset().mockResolvedValue(undefined);
});

describe("usePickerFolders: what is requested", () => {
  it.each([
    ["dashboards", 0, 0, 1],
    ["sources", 1, 0, 0],
    ["pipelines", 0, 1, 0],
  ] as const)(
    "at phone width on %s requests only that kind's folders",
    (pickerId, sourceCalls, pipelineCalls, dashboardCalls) => {
      setPhone(true);
      mount(makeStore(), pickerId, []);
      expect(mockFetchResource.mock.calls.filter(([k]) => k === "source")).toHaveLength(
        sourceCalls,
      );
      expect(mockFetchResource.mock.calls.filter(([k]) => k === "pipeline")).toHaveLength(
        pipelineCalls,
      );
      expect(mockFetchDashboard).toHaveBeenCalledTimes(dashboardCalls);
    },
  );

  it.each(["chat", "other"] as const)("at phone width on %s requests nothing", (pickerId) => {
    setPhone(true);
    mount(makeStore(), pickerId, []);
    expect(mockFetchResource).not.toHaveBeenCalled();
    expect(mockFetchDashboard).not.toHaveBeenCalled();
  });

  it.each(["dashboards", "sources", "pipelines"] as const)(
    "at desktop width on %s requests nothing and offers no model",
    (pickerId) => {
      setPhone(true);
      const phoneStore = makeStore();
      mount(phoneStore, pickerId, []);
      // The same fixture really does fetch at phone width, so the desktop assertion below is not vacuous.
      expect(mockFetchResource.mock.calls.length + mockFetchDashboard.mock.calls.length).toBe(1);
      mockFetchResource.mockClear();
      mockFetchDashboard.mockClear();

      setPhone(false);
      mount(makeStore(), pickerId, [item("a", "A")]);
      expect(mockFetchResource).not.toHaveBeenCalled();
      expect(mockFetchDashboard).not.toHaveBeenCalled();
      expect(latest.current).toBeUndefined();
    },
  );
});

describe("usePickerFolders: the model", () => {
  const pipelineState = (
    assignments: Record<string, string>,
    folders = [folder("f1", "Finance"), folder("f2", "Ops", true)],
  ) => ({
    resourceFolders: {
      pipeline: { folders, assignments, status: "succeeded" as const, error: null },
    },
  });

  it("groups items by the caller's folders in creation order, then unfiled, and finds the active folder", () => {
    setPhone(true);
    const store = makeStore(pipelineState({ p1: "f1", p3: "f1" }));
    mount(store, "pipelines", [item("p1", "One", true), item("p2", "Two"), item("p3", "Three")]);
    expect(latest.current?.folders).toEqual([
      { id: "f1", name: "Finance", collapsed: false, itemIds: ["p1", "p3"] },
      { id: "f2", name: "Ops", collapsed: true, itemIds: [] },
    ]);
    expect(latest.current?.unfiledItemIds).toEqual(["p2"]);
    expect(latest.current?.activeFolderId).toBe("f1");
  });

  it("counts a filing to a folder that no longer exists as unfiled", () => {
    setPhone(true);
    mount(makeStore(pipelineState({ p1: "gone" })), "pipelines", [item("p1", "One")]);
    expect(latest.current?.unfiledItemIds).toEqual(["p1"]);
    expect(latest.current?.activeFolderId).toBeNull();
  });

  it("a grantee's shared pipeline filed only by its owner is unfiled and the owner's folder never appears", () => {
    setPhone(true);
    // The API returns only the grantee's own folders and filings: the owner's filing of "shared" is not in them.
    const store = makeStore(pipelineState({ mine: "g1" }, [folder("g1", "Shared work")]));
    mount(store, "pipelines", [item("shared", "Shared pipe"), item("mine", "Mine")]);
    expect(latest.current?.folders.map((f) => f.name)).toEqual(["Shared work"]);
    expect(latest.current?.folders[0].itemIds).toEqual(["mine"]);
    expect(latest.current?.unfiledItemIds).toEqual(["shared"]);
  });

  it("offers no model while the caller has no folder of the kind", () => {
    setPhone(true);
    mount(makeStore(), "sources", [item("s1", "One")]);
    expect(latest.current).toBeUndefined();
  });

  it("builds each section's model from that kind's folders only, never another kind's", () => {
    setPhone(true);
    const both = {
      resourceFolders: {
        source: {
          folders: [folder("s1", "Raw")],
          assignments: { x1: "s1" },
          status: "succeeded" as const,
        },
        pipeline: {
          folders: [folder("p1", "Fin")],
          assignments: { x2: "p1" },
          status: "succeeded" as const,
        },
      },
    };
    mount(makeStore(both), "sources", [item("x1", "S"), item("x2", "T")]);
    expect(latest.current?.folders.map((f) => f.name)).toEqual(["Raw"]);
    expect(latest.current?.unfiledItemIds).toEqual(["x2"]);
    mount(makeStore(both), "pipelines", [item("x1", "S"), item("x2", "T")]);
    expect(latest.current?.folders.map((f) => f.name)).toEqual(["Fin"]);
    expect(latest.current?.unfiledItemIds).toEqual(["x1"]);
  });

  it("builds the dashboards model from the dashboard folders, not the resource folders", () => {
    setPhone(true);
    const store = makeStore({
      dashboardFolders: {
        folders: [folder("d1", "Boards")],
        assignments: { b1: "d1" },
        status: "succeeded",
      },
      resourceFolders: {
        pipeline: {
          folders: [folder("x", "Wrong")],
          assignments: { b1: "x" },
          status: "succeeded",
        },
      },
    });
    mount(store, "dashboards", [item("b1", "Board"), item("b2", "Other")]);
    expect(latest.current?.folders.map((f) => f.name)).toEqual(["Boards"]);
    expect(latest.current?.unfiledItemIds).toEqual(["b2"]);
  });
});

describe("usePickerFolders: toggling", () => {
  it("saves a resource folder's collapse through the same service and keeps no error", async () => {
    setPhone(true);
    const store = makeStore({
      resourceFolders: {
        source: {
          folders: [folder("f1", "Raw")],
          assignments: { s1: "f1" },
          status: "succeeded",
        },
      },
    });
    mount(store, "sources", [item("s1", "One")]);
    await act(async () => {
      latest.current?.onToggle("f1", true);
    });
    expect(mockUpdateResource).toHaveBeenCalledWith("source", "f1", { collapsed: true });
    expect(latest.current?.folders[0].collapsed).toBe(true);
    expect(latest.current?.error).toBeNull();
  });

  it("rolls a failed save back and reports it in the model, and a later toggle clears the error", async () => {
    setPhone(true);
    mockUpdateResource.mockRejectedValueOnce(new Error("boom"));
    const store = makeStore({
      resourceFolders: {
        pipeline: {
          folders: [folder("f1", "Fin")],
          assignments: { p1: "f1" },
          status: "succeeded",
        },
      },
    });
    mount(store, "pipelines", [item("p1", "One")]);
    await act(async () => {
      latest.current?.onToggle("f1", true);
    });
    await waitFor(() => expect(latest.current?.error).toBe("Failed to save folder state."));
    expect(latest.current?.folders[0].collapsed).toBe(false);
    await act(async () => {
      latest.current?.onToggle("f1", true);
    });
    await waitFor(() => expect(latest.current?.error).toBeNull());
  });

  it("saves a dashboard folder's collapse through the dashboard folder service", async () => {
    setPhone(true);
    const store = makeStore({
      dashboardFolders: { folders: [folder("d1", "Boards")], assignments: {}, status: "succeeded" },
    });
    mount(store, "dashboards", [item("b1", "Board")]);
    await act(async () => {
      latest.current?.onToggle("d1", true);
    });
    expect(mockUpdateDashboard).toHaveBeenCalledWith("d1", { collapsed: true });
    expect(mockUpdateResource).not.toHaveBeenCalled();
  });
});
