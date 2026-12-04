import type { PatchSet, PatchSetApplyResponse, PatchSetPreviewResponse } from "../types/patchSet";

export const samplePatchSet: PatchSet = {
  edits: [{ target: { kind: "panel", id: "p-1" }, op: "update", patch: { title: "New title" } }],
};

export const samplePreview: PatchSetPreviewResponse = {
  edits: [
    {
      index: 0,
      kind: "panel",
      op: "update",
      before: { id: "p-1", title: "Old title" },
      after: { id: "p-1", title: "New title" },
      impact: [],
    },
  ],
};

export const sampleApplyResponse: PatchSetApplyResponse = {
  edits: [
    {
      index: 0,
      status: "applied",
      resultingState: { id: "p-1", dashboardId: "dash-1", title: "New title" },
    },
  ],
};
