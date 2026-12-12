import { createSelector } from "@reduxjs/toolkit";

import type { RootState } from "../../../store/store";
import type { PipelineCallerRole, PipelineSummary } from "../types/pipelineStep";

// HEL-2077 -- the one place the client decides whether a pipeline LIST ITEM is the caller's own or shared with them.
// (`PipelineCallerRole` is the same three-value type, but it describes the caller on ONE pipeline's analyze result;
// this is the role of an item in the loaded list.)
//
// Fail-closed: the effective role is the server's `accessRole` when present. When it is absent, the caller is the owner
// only if the item's `ownerId` is the signed-in user; a different or missing owner is a viewer. A hand-built fixture
// with no `ownerId` therefore reads as shared and loses the owner-only actions.

type RoleSource = Pick<PipelineSummary, "accessRole" | "ownerId">;

export function pipelineListRole(
  pipeline: RoleSource,
  currentUserId: string | null | undefined,
): PipelineCallerRole {
  if (pipeline.accessRole !== undefined) return pipeline.accessRole;
  return pipeline.ownerId != null && pipeline.ownerId === currentUserId ? "owner" : "viewer";
}

/** Shared with the user (editor or viewer): the items that carry the "Shared" marker. */
export function isSharedPipeline(
  pipeline: RoleSource,
  currentUserId: string | null | undefined,
): boolean {
  return pipelineListRole(pipeline, currentUserId) !== "owner";
}

const selectItems = (state: RootState) => state.pipelines.items;
const selectUserId = (state: RootState) => state.auth?.currentUser?.id ?? null;

/** The pipelines the user owns: what every reader of the list other than the Pipelines page, the side list and the
 *  picker sees, so none of them starts offering a pipeline shared with the user. */
export const selectOwnedPipelines = createSelector(
  [selectItems, selectUserId],
  (items, userId): PipelineSummary[] =>
    items.filter((p) => pipelineListRole(p, userId) === "owner"),
);
