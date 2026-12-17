import { PATCH_SET_TARGET_KINDS, type Edit, type PatchSet } from "./types/patchSet";
import { canUndoPatchSet, undoUnavailableReason } from "./undoSupport";

const OPS: Edit["op"][] = ["create", "update", "delete"];
// Mirrors the server's `PatchSetUndoService.restoreOne` arms (HEL-2176): every other pair is unavailable.
const UNDOABLE = new Set([
  "panel create",
  "panel update",
  "panel delete",
  "dashboard create",
  "dashboard update",
  "dataSource create",
  "dataSource update",
  "pipeline create",
  "pipeline update",
  "pipelineStep create",
  "pipelineStep update",
  "pipelineStep delete",
  "output create",
  "output update",
]);

function setOf(kind: string, op: Edit["op"]): PatchSet {
  return { edits: [{ target: { kind: kind as never, id: "x" }, op }] };
}

describe("undoSupport", () => {
  it("classifies every schema kind x op pair, matching the server's restore arms", () => {
    // `PATCH_SET_TARGET_KINDS` is itself pinned to the schema enums by `patchSetTargetKinds.guard.test.ts`.
    expect(PATCH_SET_TARGET_KINDS.length).toBe(6);
    for (const kind of PATCH_SET_TARGET_KINDS) {
      for (const op of OPS) {
        expect({ pair: `${kind} ${op}`, can: canUndoPatchSet(setOf(kind, op)) }).toEqual({
          pair: `${kind} ${op}`,
          can: UNDOABLE.has(`${kind} ${op}`),
        });
      }
    }
  });

  it("names the plain noun of the first edit that cannot be undone, never an internal kind", () => {
    expect(undoUnavailableReason(setOf("output", "delete"))).toBe(
      "Undo isn't available: removing an Output can't be undone.",
    );
    expect(undoUnavailableReason(setOf("dataSource", "delete"))).toBe(
      "Undo isn't available: removing a data source can't be undone.",
    );
    expect(undoUnavailableReason(setOf("pipeline", "delete"))).toBe(
      "Undo isn't available: removing a pipeline can't be undone.",
    );
    expect(undoUnavailableReason(setOf("dashboard", "delete"))).toBe(
      "Undo isn't available: removing a dashboard can't be undone.",
    );
    expect(undoUnavailableReason(setOf("output", "update"))).toBeNull();
  });

  it("is unavailable when any one edit in the set cannot be undone", () => {
    const mixed: PatchSet = {
      edits: [
        { target: { kind: "panel", id: "p" }, op: "update" },
        { target: { kind: "output", id: "o" }, op: "delete" },
      ],
    };
    expect(canUndoPatchSet(mixed)).toBe(false);
  });
});
