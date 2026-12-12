import type { RootState } from "../../../store/store";
import type { PipelineSummary } from "../types/pipelineStep";
import { isSharedPipeline, pipelineListRole, selectOwnedPipelines } from "./pipelineListAccess";

function item(id: string, extra: Partial<PipelineSummary> = {}): PipelineSummary {
  return {
    id,
    name: id,
    roots: [],
    lastRunStatus: null,
    lastRunAt: null,
    lastRunRowCount: null,
    ...extra,
  };
}

describe("pipelineListRole (HEL-2077)", () => {
  it("returns the server's accessRole first, whatever the owner id says", () => {
    expect(pipelineListRole(item("a", { accessRole: "editor", ownerId: "me" }), "me")).toBe(
      "editor",
    );
    expect(pipelineListRole(item("a", { accessRole: "owner", ownerId: "x" }), "me")).toBe("owner");
    expect(pipelineListRole(item("a", { accessRole: "viewer" }), "me")).toBe("viewer");
  });

  it("falls back to the owner id, and fails closed to viewer without a match", () => {
    expect(pipelineListRole(item("a", { ownerId: "me" }), "me")).toBe("owner");
    expect(pipelineListRole(item("a", { ownerId: "other" }), "me")).toBe("viewer");
    expect(pipelineListRole(item("a"), "me")).toBe("viewer");
    expect(pipelineListRole(item("a", { ownerId: null }), null)).toBe("viewer");
    expect(pipelineListRole(item("a", { ownerId: "me" }), null)).toBe("viewer");
  });

  it("marks an item shared unless the caller owns it", () => {
    expect(isSharedPipeline(item("a", { accessRole: "owner" }), "me")).toBe(false);
    expect(isSharedPipeline(item("a", { accessRole: "editor" }), "me")).toBe(true);
    expect(isSharedPipeline(item("a"), "me")).toBe(true);
  });
});

describe("selectOwnedPipelines (HEL-2077)", () => {
  const state = (items: PipelineSummary[], userId: string | null) =>
    ({
      pipelines: { items },
      auth: { currentUser: userId === null ? null : { id: userId } },
    }) as unknown as RootState;

  it("keeps only the pipelines the caller owns", () => {
    const items = [
      item("own", { accessRole: "owner" }),
      item("viewer", { accessRole: "viewer", ownerId: "other" }),
      item("editor", { accessRole: "editor", ownerId: "other" }),
      item("legacy", { ownerId: "me" }),
      item("bare"),
    ];
    expect(selectOwnedPipelines(state(items, "me")).map((p) => p.id)).toEqual(["own", "legacy"]);
  });

  it("is empty for a user whose only pipelines are shared with them", () => {
    const items = [item("s", { accessRole: "viewer", ownerId: "other" })];
    expect(selectOwnedPipelines(state(items, "me"))).toEqual([]);
  });

  it("returns the same array while the state it reads is unchanged", () => {
    const s = state([item("own", { accessRole: "owner" })], "me");
    expect(selectOwnedPipelines(s)).toBe(selectOwnedPipelines(s));
  });
});
