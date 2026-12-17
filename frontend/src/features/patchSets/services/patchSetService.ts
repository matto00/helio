import { invalidateAll } from "../../panels/state/outputFreshness";
import { httpClient } from "../../../services/httpClient";
import type {
  PatchSet,
  PatchSetApplyResponse,
  PatchSetPreviewResponse,
  PatchSetUndoResponse,
} from "../types/patchSet";
import { recordOutputSettingsFromOutcomes } from "./recordPatchSetOutputSettings";

/** Compute a patch set's before/after diff + impact hints WITHOUT writing
 *  anything (HEL-408). Mirrors `proposalService.applyDashboardProposal`'s
 *  exact `httpClient.post` shape. */
export async function previewPatchSet(patchSet: PatchSet): Promise<PatchSetPreviewResponse> {
  const response = await httpClient.post<PatchSetPreviewResponse>(
    "/api/patch-sets/preview",
    patchSet,
  );
  return response.data;
}

/** Apply an accepted patch set (HEL-406's existing endpoint — no backend
 *  change made by this ticket). Atomic: a mid-set failure rolls back every
 *  already-applied edit. */
export async function applyPatchSet(patchSet: PatchSet): Promise<PatchSetApplyResponse> {
  const response = await httpClient.post<PatchSetApplyResponse>("/api/patch-sets/apply", patchSet);
  invalidateAll();
  // HEL-2172 D4.3: recorded here, in the service, so the Undo toast, the thunk and any direct caller all get it.
  recordOutputSettingsFromOutcomes(response.data.edits, patchSet);
  return response.data;
}

/** Undo a previously-applied patch set (HEL-413). Atomic: either every
 *  journaled edit restores, or (on a conflict) none does. */
export async function undoPatchSet(applicationId: string): Promise<PatchSetUndoResponse> {
  const response = await httpClient.post<PatchSetUndoResponse>(
    `/api/patch-sets/${applicationId}/undo`,
  );
  invalidateAll();
  // The undo request does not carry the original edits, so each restored state names its own Output; an outcome that
  // restored something without saying what raises the session floor.
  recordOutputSettingsFromOutcomes(response.data.edits, null);
  return response.data;
}
