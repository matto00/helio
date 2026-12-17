import { createNameIndex, EMPTY_NAME_INDEX } from "../../../shared/resourceNames";
import { undoResultToast } from "./undoToast";
import type { PatchSet, PatchSetUndoResponse } from "../types/patchSet";

const onePanel: PatchSet = {
  edits: [{ target: { kind: "panel", id: "p" }, op: "update", patch: { title: "Sales" } }],
};

function undoToast(response: PatchSetUndoResponse, patchSet: PatchSet = onePanel) {
  return undoResultToast(response, patchSet, EMPTY_NAME_INDEX);
}

function responseWith(
  ...sources: NonNullable<PatchSetUndoResponse["edits"][number]["inlineSources"]>
): PatchSetUndoResponse {
  return { edits: [{ index: 0, status: "restored", newId: "p", inlineSources: sources }] };
}

describe("undoResultToast, a full undo (HEL-1493)", () => {
  it("is a plain success toast when the outcome has no inlineSources", () => {
    expect(undoToast({ edits: [{ index: 0, status: "restored" }] })).toEqual({
      variant: "success",
      message: "Undone.",
    });
  });

  it("is a plain success toast for an empty edits list and for a recreated edit", () => {
    expect(undoToast({ edits: [] })).toEqual({ variant: "success", message: "Undone." });
    expect(undoToast({ edits: [{ index: 0, status: "recreated" }] }).message).toBe("Undone.");
  });

  it("stays a plain success toast when every inline source was removed or already gone", () => {
    const toast = undoToast(
      responseWith(
        { id: "a", name: "A", result: "removed" },
        { id: "b", name: null, result: "alreadyGone" },
      ),
    );
    expect(toast).toEqual({ variant: "success", message: "Undone." });
  });

  it("adds one line per kept source using that source's own reason, as a longer-lived warning", () => {
    const toast = undoToast(
      responseWith(
        { id: "a", name: "Sales", result: "kept", reason: "Referenced by pipeline P (p-1)." },
        { id: "b", name: "Costs", result: "kept", reason: "The data source could not be removed." },
        { id: "c", name: "Gone", result: "removed" },
      ),
    );
    expect(toast.variant).toBe("warning");
    expect(toast.duration).toBeGreaterThan(4000);
    expect(toast.message.split("\n")).toEqual([
      "Undone.",
      'Kept data source "Sales": Referenced by pipeline P (p-1).',
      'Kept data source "Costs": The data source could not be removed.',
    ]);
  });

  it("falls back to an unnamed label when the kept source has no name", () => {
    const toast = undoToast(
      responseWith({ id: "a", result: "kept", reason: "Remove each reference first." }),
    );
    expect(toast.message).toBe("Undone.\nKept a data source: Remove each reference first.");
  });

  it("renders the backend's in-use reason as one id-free line without delete-flow advice", () => {
    const toast = undoToast(
      responseWith({
        id: "430cda43-47ce-43f2-b334-7790d65a55cb",
        name: "Sales",
        result: "kept",
        reason: 'still used by pipeline "Holder of Sales", 1 you cannot access.',
      }),
    );
    expect(toast.message).toBe(
      'Undone.\nKept data source "Sales": still used by pipeline "Holder of Sales", 1 you cannot access.',
    );
    expect(toast.message).not.toMatch(/[0-9a-f]{8}-[0-9a-f]{4}-/i);
    expect(toast.message).not.toMatch(/Remove each reference/);
  });
});

describe("undoResultToast, an undo that left edits behind (HEL-2179)", () => {
  const threeEdits: PatchSet = {
    edits: [
      { target: { kind: "panel", id: "a" }, op: "update", patch: { title: "Sales" } },
      { target: { kind: "output", id: "b" }, op: "update", patch: { name: "Revenue" } },
      { target: { kind: "panel", id: "c" }, op: "update", patch: { title: "Costs" } },
    ],
  };

  it("is a longer-lived warning that names each change not undone, in index order, and the rest as undone", () => {
    const toast = undoToast(
      {
        edits: [
          { index: 2, status: "restored" },
          { index: 1, status: "failed" },
          { index: 0, status: "notAttempted" },
        ],
      },
      threeEdits,
    );
    expect(toast.variant).toBe("warning");
    expect(toast.duration).toBeGreaterThan(4000);
    expect(toast.message.split("\n")).toEqual([
      "Partly undone. These changes were not undone:",
      "- the change to the Sales panel",
      "- the change to the Revenue Output",
      "Everything else was undone.",
    ]);
  });

  it("is a longer-lived error when no edit was undone", () => {
    const toast = undoToast({ edits: [{ index: 0, status: "failed" }] });
    expect(toast.variant).toBe("error");
    expect(toast.duration).toBeGreaterThan(4000);
    expect(toast.message.split("\n")).toEqual([
      "Nothing was undone. These changes could not be undone:",
      "- the change to the Sales panel",
    ]);
  });

  it("gives three unnamed panels three lines, never merged", () => {
    const unnamed: PatchSet = {
      edits: [0, 1, 2].map((n) => ({
        target: { kind: "panel" as const, id: `p${n}` },
        op: "update" as const,
        patch: { config: {} },
      })),
    };
    const toast = undoToast(
      { edits: [0, 1, 2].map((index) => ({ index, status: "notAttempted" as const })) },
      unnamed,
    );
    expect(toast.message.split("\n").filter((line) => line.startsWith("- "))).toEqual([
      "- the change to a panel",
      "- the change to a panel",
      "- the change to a panel",
    ]);
  });

  it("treats a status it does not know as not undone", () => {
    const toast = undoToast({
      edits: [{ index: 0, status: "mystery" as unknown as "failed" }],
    });
    expect(toast.message).toContain("Nothing was undone");
  });

  it("names a change from the name index when the edit carries no name, and keeps the kept-source lines", () => {
    const patchSet: PatchSet = {
      edits: [
        { target: { kind: "panel", id: "a" }, op: "update", patch: { config: {} } },
        { target: { kind: "panel", id: "b" }, op: "update", patch: { config: {} } },
      ],
    };
    const index = createNameIndex([{ id: "a", kind: "panel", name: "Orders" }]);
    const toast = undoResultToast(
      {
        edits: [
          {
            index: 1,
            status: "restored",
            inlineSources: [{ id: "s", name: "Raw", result: "kept", reason: "Still in use." }],
          },
          { index: 0, status: "failed" },
        ],
      },
      patchSet,
      index,
    );
    expect(toast.message.split("\n")).toEqual([
      "Partly undone. These changes were not undone:",
      "- the change to the Orders panel",
      "Everything else was undone.",
      'Kept data source "Raw": Still in use.',
    ]);
  });

  it("never shows an id, an edit number, a camelCase kind or a status word", () => {
    const patchSet: PatchSet = {
      edits: [
        { target: { kind: "pipelineStep", id: "x" }, op: "update", patch: { config: {} } },
        { target: { kind: "dataSource", id: "y" }, op: "delete" },
      ],
    };
    const toast = undoToast(
      {
        edits: [
          { index: 0, status: "failed" },
          { index: 1, status: "notAttempted" },
        ],
      },
      patchSet,
    );
    expect(toast.message).not.toMatch(/edit |dataSource|pipelineStep|failed|notAttempted/);
  });
});
