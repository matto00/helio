import {
  applyPatchSet,
  invalidateAffectedState,
  patchSetsReducer,
  previewPatchSet,
  undoPatchSet,
} from "./patchSetsSlice";
import type { RootState } from "../../../store/store";
import type { PatchSet, PatchSetUndoResponse } from "../types/patchSet";
import { sampleApplyResponse, samplePatchSet, samplePreview } from "../test/patchSetsSliceFixtures";

describe("patchSetsSlice", () => {
  it("starts idle with no preview and no error", () => {
    const state = patchSetsReducer(undefined, { type: "@@INIT" });
    expect(state.preview).toBeNull();
    expect(state.previewStatus).toBe("idle");
    expect(state.previewError).toBeNull();
    expect(state.applyStatus).toBe("idle");
    expect(state.applyError).toBeNull();
  });

  it("sets previewStatus to loading and clears previewError on previewPatchSet.pending", () => {
    const withError = patchSetsReducer(
      undefined,
      previewPatchSet.rejected(new Error("boom"), "req-1", samplePatchSet, "Preview failed."),
    );

    const state = patchSetsReducer(withError, previewPatchSet.pending("req-2", samplePatchSet));
    expect(state.previewStatus).toBe("loading");
    expect(state.previewError).toBeNull();
  });

  it("stores the preview and marks succeeded on previewPatchSet.fulfilled", () => {
    const state = patchSetsReducer(
      undefined,
      previewPatchSet.fulfilled(samplePreview, "req-1", samplePatchSet),
    );
    expect(state.previewStatus).toBe("succeeded");
    expect(state.preview).toEqual(samplePreview);
  });

  it("marks failed and carries the server message on previewPatchSet.rejected", () => {
    const action = previewPatchSet.rejected(
      new Error("Rejected"),
      "req-1",
      samplePatchSet,
      "Edit target not found.",
    );
    const state = patchSetsReducer(undefined, action);
    expect(state.previewStatus).toBe("failed");
    expect(state.previewError).toBe("Edit target not found.");
    expect(state.preview).toBeNull();
  });

  it("marks applyStatus succeeded on applyPatchSet.fulfilled", () => {
    const state = patchSetsReducer(
      undefined,
      applyPatchSet.fulfilled(sampleApplyResponse, "req-1", samplePatchSet),
    );
    expect(state.applyStatus).toBe("succeeded");
    expect(state.applyError).toBeNull();
  });

  it("marks applyStatus failed and carries the server message on applyPatchSet.rejected", () => {
    const action = applyPatchSet.rejected(
      new Error("Rejected"),
      "req-1",
      samplePatchSet,
      "Cannot delete Output: one or more panels are bound to it",
    );
    const state = patchSetsReducer(undefined, action);
    expect(state.applyStatus).toBe("failed");
    expect(state.applyError).toBe("Cannot delete Output: one or more panels are bound to it");
  });

  it("carries the message of a structured PATCH_SET_STALE rejection into applyError (HEL-1458)", () => {
    const action = applyPatchSet.rejected(new Error("Rejected"), "req-1", samplePatchSet, {
      code: "PATCH_SET_STALE",
      message: "Nothing was applied: changed since the preview: edit 0 (panel p-1).",
      staleTargets: [{ index: 0, kind: "panel", id: "p-1" }],
    });
    const state = patchSetsReducer(undefined, action);
    expect(state.applyStatus).toBe("failed");
    expect(state.applyError).toBe(
      "Nothing was applied: changed since the preview: edit 0 (panel p-1).",
    );
  });

  it("carries the message of a structured PATCH_SET_ALREADY_APPLIED rejection into applyError (HEL-1522)", () => {
    const action = applyPatchSet.rejected(new Error("Rejected"), "req-1", samplePatchSet, {
      code: "PATCH_SET_ALREADY_APPLIED",
      message: "This proposal was already applied.",
    });
    const state = patchSetsReducer(undefined, action);
    expect(state.applyStatus).toBe("failed");
    expect(state.applyError).toBe("This proposal was already applied.");
  });

  const sampleUndoArg = { applicationId: "app-1", patchSet: samplePatchSet };
  const sampleUndoResponse: PatchSetUndoResponse = {
    edits: [{ index: 0, status: "restored" }],
  };

  it("marks undoStatus succeeded on undoPatchSet.fulfilled", () => {
    const state = patchSetsReducer(
      undefined,
      undoPatchSet.fulfilled(sampleUndoResponse, "req-1", sampleUndoArg),
    );
    expect(state.undoStatus).toBe("succeeded");
    expect(state.undoError).toBeNull();
  });

  it("marks undoStatus failed and carries the server message on undoPatchSet.rejected", () => {
    const action = undoPatchSet.rejected(
      new Error("Rejected"),
      "req-1",
      sampleUndoArg,
      "edit 0 (panel update): panel p-1 was changed since the patch set was applied",
    );
    const state = patchSetsReducer(undefined, action);
    expect(state.undoStatus).toBe("failed");
    expect(state.undoError).toBe(
      "edit 0 (panel update): panel p-1 was changed since the patch set was applied",
    );
  });

  // ── invalidateAffectedState (skeptic evaluation-1.md CR1 regression guard) ─
  //
  // `applyPatchSet` dispatches this after a successful apply so the SPA's
  // in-memory `panelsSlice`/`dashboardsSlice` caches reflect what was just
  // written, instead of silently showing stale data until a manual reload
  // (reproduced live in evaluation-1.md's Phase 3 UI review).

  describe("invalidateAffectedState: source list after an undo that removed inline sources (HEL-1493)", () => {
    const pipelineCreate: PatchSet = {
      edits: [{ target: { kind: "pipeline" }, op: "create", patch: { name: "P" } }],
    };
    const dispatchCount = (dispatch: jest.Mock) =>
      dispatch.mock.calls.filter(([arg]) => typeof arg === "function").length;
    const run = (inlineSources: { id: string; result: string }[] | undefined) => {
      const dispatch = jest.fn();
      invalidateAffectedState(
        pipelineCreate,
        [{ index: 0, newId: "p-1", inlineSources }],
        dispatch as unknown as Parameters<typeof invalidateAffectedState>[2],
        () => ({ panels: { loadedDashboardId: null } }) as unknown as RootState,
      );
      return dispatch;
    };

    it("re-fetches the sources and their references when an inline source was removed", () => {
      expect(dispatchCount(run([{ id: "s", result: "removed" }]))).toBe(2);
    });
    it("re-fetches the sources and their references when an inline source was already gone", () => {
      expect(dispatchCount(run([{ id: "s", result: "alreadyGone" }]))).toBe(2);
    });
    it("re-fetches only the references (not the list) when every inline source was kept", () => {
      expect(dispatchCount(run([{ id: "s", result: "kept" }]))).toBe(1);
    });
    it("does not re-fetch when the outcome lists no inline sources", () => {
      expect(dispatchCount(run(undefined))).toBe(0);
    });
  });
});
