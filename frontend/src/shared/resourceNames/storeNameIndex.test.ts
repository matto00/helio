// HEL-2041 D1 -- the store adapter builds a NameIndex from loaded workspace slices (read only, no fetch).
import type { RootState } from "../../store/store";
import { selectStoreNameIndex } from "./storeNameIndex";

function stateWith(slices: {
  dashboards?: unknown[];
  pipelines?: unknown[];
  sources?: unknown[];
  outputs?: unknown[];
  connectors?: unknown[];
}): RootState {
  return {
    dashboards: { items: slices.dashboards ?? [] },
    pipelines: { items: slices.pipelines ?? [] },
    sources: { items: slices.sources ?? [] },
    outputs: { allItems: slices.outputs ?? [] },
    connectors: { items: slices.connectors ?? [] },
  } as unknown as RootState;
}

describe("selectStoreNameIndex", () => {
  it("indexes dashboards, pipelines, data sources, Outputs and connectors by id with their kinds", () => {
    const index = selectStoreNameIndex(
      stateWith({
        dashboards: [{ id: "d1", name: "Sales overview" }],
        pipelines: [{ id: "pl1", name: "Orders" }],
        sources: [{ id: "s1", name: "Orders CSV" }],
        outputs: [{ id: "o1", name: "Revenue" }],
        connectors: [{ id: "c1", name: "Weather" }],
      }),
    );
    expect(index.get("d1")).toEqual({ kind: "dashboard", name: "Sales overview" });
    expect(index.get("pl1")).toEqual({ kind: "pipeline", name: "Orders" });
    expect(index.get("s1")).toEqual({ kind: "dataSource", name: "Orders CSV" });
    expect(index.get("o1")).toEqual({ kind: "output", name: "Revenue" });
    expect(index.get("c1")).toEqual({ kind: "connector", name: "Weather" });
    expect(index.get("nope")).toBeUndefined();
  });

  it("is memoised on unchanged slices", () => {
    const state = stateWith({ dashboards: [{ id: "d1", name: "A" }] });
    expect(selectStoreNameIndex(state)).toBe(selectStoreNameIndex(state));
  });
});
