import { configureStore } from "@reduxjs/toolkit";

import { listAllOutputs } from "../../pipelines/services/outputService";
import { fetchAllOutputs, outputsReducer } from "../../pipelines/state/outputsSlice";
import type { Output } from "../../pipelines/types/output";
import { refreshListsForEdits } from "./refreshListsForEdits";

// HEL-2043 (skeptic-final-3 CR1): an apply and an Undo read the workspace's all-Outputs list again -- only when something loaded
// it or is loading it -- without a "loading" flash, with the newest read winning, and keeping the list when a re-read fails.
jest.mock("../../pipelines/services/outputService");
jest.mock("../../pipelines/state/pipelinesThunks", () => ({
  ...jest.requireActual("../../pipelines/state/pipelinesThunks"),
  refreshPipelineList: () => ({ type: "t/refreshPipelineList" }),
  fetchPipelineById: () => ({ type: "t/byId" }),
  fetchPipelineSteps: () => ({ type: "t/steps" }),
}));
jest.mock("../../sources/state/sourcesSlice", () => ({
  ...jest.requireActual("../../sources/state/sourcesSlice"),
  fetchSources: () => ({ type: "t/src" }),
}));

const list = listAllOutputs as jest.MockedFunction<typeof listAllOutputs>;
const out = (id: string, name: string) => ({ id, name, pipelineId: "p1" }) as unknown as Output;

function setup() {
  const store = configureStore({
    reducer: {
      outputs: outputsReducer,
      pipelines: (state: { currentPipeline: null } = { currentPipeline: null }) => state,
    },
    middleware: (gdm) => gdm({ serializableCheck: false, immutableCheck: false }),
  });
  const statuses: string[] = [];
  store.subscribe(() => statuses.push(store.getState().outputs.allStatus));
  const apply = (edits: Parameters<typeof refreshListsForEdits>[0]) =>
    refreshListsForEdits(edits, store.dispatch as never, store.getState as never);
  return { store, statuses, apply };
}

const deferred = <T>() => {
  let resolve!: (v: T) => void;
  let reject!: (e: unknown) => void;
  const promise = new Promise<T>((a, b) => {
    resolve = a;
    reject = b;
  });
  return { promise, resolve, reject };
};
const flush = () => new Promise((r) => setTimeout(r, 0));

beforeEach(() => list.mockReset());

describe("refreshListsForEdits: the all-Outputs list", () => {
  it("sends nothing when the list was never loaded", async () => {
    const { apply } = setup();
    apply("all");
    await flush();
    expect(list).not.toHaveBeenCalled();
  });

  it.each([
    ["an apply", "all" as const],
    ["an Undo of Output edits", [{ target: { kind: "output" }, op: "update" }]],
    ["an Undo of a pipeline delete", [{ target: { kind: "pipeline" }, op: "delete" }]],
  ])(
    "%s reads it again, keeps the shown list until the new one lands, and never shows loading",
    async (_n, edits) => {
      const { store, statuses, apply } = setup();
      list.mockResolvedValueOnce([out("o1", "Orders")]);
      await store.dispatch(fetchAllOutputs());
      statuses.length = 0;
      const d = deferred<Output[]>();
      list.mockReturnValueOnce(d.promise);
      apply(edits);
      expect(store.getState().outputs.allItems.map((o) => o.name)).toEqual(["Orders"]);
      d.resolve([out("o1", "Orders renamed"), out("o2", "Fresh output")]);
      await flush();
      expect(store.getState().outputs.allItems.map((o) => o.name)).toEqual([
        "Orders renamed",
        "Fresh output",
      ]);
      expect(statuses).not.toContain("loading");
      expect(store.getState().outputs.allStatus).toBe("succeeded");
    },
  );

  it("does not read it for panel or dashboard edits", async () => {
    const { store, apply } = setup();
    list.mockResolvedValueOnce([out("o1", "Orders")]);
    await store.dispatch(fetchAllOutputs());
    list.mockClear();
    apply([{ target: { kind: "panel" }, op: "update" }]);
    await flush();
    expect(list).not.toHaveBeenCalled();
  });

  it("a load already in flight when the apply lands: its older answer does not win", async () => {
    const { store, apply } = setup();
    const older = deferred<Output[]>();
    const newer = deferred<Output[]>();
    list.mockReturnValueOnce(older.promise).mockReturnValueOnce(newer.promise);
    void store.dispatch(fetchAllOutputs());
    expect(store.getState().outputs.allStatus).toBe("loading");
    apply("all");
    newer.resolve([out("o1", "After the apply")]);
    await flush();
    older.resolve([out("o1", "Before the apply")]);
    await flush();
    expect(store.getState().outputs.allItems.map((o) => o.name)).toEqual(["After the apply"]);
    expect(store.getState().outputs.allStatus).toBe("succeeded");
  });

  it("a re-read that fails keeps the list on screen and the status", async () => {
    const { store, apply } = setup();
    list.mockResolvedValueOnce([out("o1", "Orders")]);
    await store.dispatch(fetchAllOutputs());
    list.mockRejectedValueOnce(new Error("down"));
    apply("all");
    await flush();
    expect(store.getState().outputs.allItems.map((o) => o.name)).toEqual(["Orders"]);
    expect(store.getState().outputs.allStatus).toBe("succeeded");
  });

  it("a re-read that replaces a load that never finished and fails ends failed, so the next reader retries", async () => {
    const { store, apply } = setup();
    list.mockReturnValueOnce(new Promise(() => undefined));
    void store.dispatch(fetchAllOutputs());
    list.mockRejectedValueOnce(new Error("down"));
    apply("all");
    await flush();
    expect(store.getState().outputs.allStatus).toBe("failed");
  });
});
