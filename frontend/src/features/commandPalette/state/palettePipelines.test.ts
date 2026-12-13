// HEL-2094 task 4.2 -- `selectPalettePipelines`: shared pipelines only once the open's read has landed.
import type { RootState } from "../../../store/store";
import { pipelinesReducer } from "../../pipelines/state/pipelinesSlice";
import type { PipelineSummary } from "../../pipelines/types/pipelineStep";
import { selectPalettePipelines, selectPalettePipelinesIndexing } from "./palettePipelines";

const item = (
  id: string,
  accessRole: PipelineSummary["accessRole"],
  ownerId?: string,
): PipelineSummary => ({
  id,
  name: id,
  accessRole,
  ownerId,
  roots: [],
  lastRunStatus: null,
  lastRunAt: null,
  lastRunRowCount: null,
});

function rootState(items: PipelineSummary[], fresh: boolean, pending = false): RootState {
  return {
    auth: { currentUser: { id: "me" } },
    pipelines: {
      ...pipelinesReducer(undefined, { type: "@@INIT" }),
      items,
      paletteReadFresh: fresh,
      paletteReadPending: pending,
    },
  } as unknown as RootState;
}

describe("selectPalettePipelines", () => {
  const items = [
    item("own", "owner", "me"),
    item("vw", "viewer", "other"),
    item("ed", "editor", "other"),
  ];

  it("has no shared pipelines until the open's read is fresh", () => {
    const { owned, shared } = selectPalettePipelines(rootState(items, false));
    expect(owned.map((p) => p.id)).toEqual(["own"]);
    expect(shared).toEqual([]);
  });

  it("lists viewer and editor items as shared once fresh, the owner's never", () => {
    const { owned, shared } = selectPalettePipelines(rootState(items, true));
    expect(owned.map((p) => p.id)).toEqual(["own"]);
    expect(shared.map((p) => p.id)).toEqual(["vw", "ed"]);
  });

  it("treats a missing accessRole with a foreign ownerId as shared", () => {
    const { shared } = selectPalettePipelines(
      rootState([item("x", undefined, "other"), item("y", undefined, undefined)], true),
    );
    expect(shared.map((p) => p.id)).toEqual(["x", "y"]);
  });

  it("reports indexing only while the read is pending and not fresh", () => {
    expect(selectPalettePipelinesIndexing(rootState(items, false, true))).toBe(true);
    expect(selectPalettePipelinesIndexing(rootState(items, true, false))).toBe(false);
    expect(selectPalettePipelinesIndexing(rootState(items, false, false))).toBe(false);
  });
});
