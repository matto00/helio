import { createNameIndex, EMPTY_NAME_INDEX } from "../../shared/resourceNames";
import { describeUndoChange } from "./undoChangeText";
import type { Edit } from "./types/patchSet";

const UUID = "430cda43-47ce-43f2-b334-7790d65a55cb";

describe("describeUndoChange (HEL-2179)", () => {
  it("names an update by the patch's own name or title", () => {
    const panel: Edit = {
      target: { kind: "panel", id: "p1" },
      op: "update",
      patch: { title: "Sales" },
    };
    const output: Edit = {
      target: { kind: "output", id: "o1" },
      op: "update",
      patch: { name: "Revenue" },
    };
    expect(describeUndoChange(panel, EMPTY_NAME_INDEX)).toBe("the change to the Sales panel");
    expect(describeUndoChange(output, EMPTY_NAME_INDEX)).toBe("the change to the Revenue Output");
  });

  it("falls back to the index, then to a type phrase, never the id", () => {
    const edit: Edit = { target: { kind: "panel", id: "p1" }, op: "update", patch: { config: {} } };
    const index = createNameIndex([{ id: "p1", kind: "panel", name: "Orders" }]);
    expect(describeUndoChange(edit, index)).toBe("the change to the Orders panel");
    expect(describeUndoChange(edit, EMPTY_NAME_INDEX)).toBe("the change to a panel");
  });

  it("names a create and a delete, and a create has no id to look up", () => {
    const create: Edit = { target: { kind: "dataSource" }, op: "create", patch: { name: "Costs" } };
    const bare: Edit = { target: { kind: "dataSource" }, op: "create" };
    const remove: Edit = { target: { kind: "dashboard", id: "d1" }, op: "delete" };
    expect(describeUndoChange(create, EMPTY_NAME_INDEX)).toBe("adding the Costs data source");
    expect(describeUndoChange(bare, EMPTY_NAME_INDEX)).toBe("adding a data source");
    expect(describeUndoChange(remove, EMPTY_NAME_INDEX)).toBe("removing a dashboard");
  });

  it("ignores a name that is really an id", () => {
    const edit: Edit = {
      target: { kind: "panel", id: "p1" },
      op: "update",
      patch: { title: UUID },
    };
    expect(describeUndoChange(edit, EMPTY_NAME_INDEX)).toBe("the change to a panel");
  });

  it("says a change when the edit is missing or its kind is unknown", () => {
    expect(describeUndoChange(undefined, EMPTY_NAME_INDEX)).toBe("a change");
    const unknown = { target: { kind: "mystery", id: "x" }, op: "update" } as unknown as Edit;
    expect(describeUndoChange(unknown, EMPTY_NAME_INDEX)).toBe("a change");
  });

  it("never shows an id, an edit number, a camelCase kind or a status word", () => {
    const edits: Edit[] = [
      { target: { kind: "pipelineStep", id: UUID }, op: "update", patch: { config: {} } },
      { target: { kind: "dataSource", id: UUID }, op: "delete" },
      { target: { kind: "panel", id: UUID }, op: "update", patch: { title: UUID } },
    ];
    for (const edit of edits) {
      const text = describeUndoChange(edit, EMPTY_NAME_INDEX);
      expect(text).not.toMatch(/[0-9a-f]{8}-[0-9a-f]{4}-/i);
      expect(text).not.toMatch(/edit |dataSource|pipelineStep|failed|notAttempted/);
    }
  });
});
