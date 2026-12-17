import { useCallback, useEffect, useState } from "react";

import { useAppDispatch } from "../../../hooks/reduxHooks";
import { previewPatchSet } from "../state/patchSetsSlice";
import type { PatchSet, PatchSetPreviewResponse } from "../types/patchSet";

export interface PatchSetPreviewState {
  preview: PatchSetPreviewResponse | null;
  previewError: string | null;
  /** Fetches a fresh preview (and fresh fingerprints): the preview is cleared while it loads. */
  repreview: () => void;
}

/** The patch-set review's preview load (HEL-408), moved out of the page by HEL-2043 so the in-conversation card and the
 *  review page share it: previews `patchSet` whenever it changes (and on `repreview`) while `enabled`, and never writes.
 *  The fingerprints the preview carries are what apply sends back (`stampFingerprints`), so a patch set changed since
 *  the preview is refused by the server. */
export function usePatchSetPreview(
  patchSet: PatchSet | null | undefined,
  enabled = true,
): PatchSetPreviewState {
  const dispatch = useAppDispatch();
  const [preview, setPreview] = useState<PatchSetPreviewResponse | null>(null);
  const [previewError, setPreviewError] = useState<string | null>(null);
  const [nonce, setNonce] = useState(0);

  useEffect(() => {
    if (!enabled || !patchSet) return;
    let active = true;
    dispatch(previewPatchSet(patchSet))
      .unwrap()
      .then((result) => {
        if (active) setPreview(result);
      })
      .catch((err) => {
        if (active) {
          setPreviewError(typeof err === "string" ? err : "Failed to preview the patch set.");
        }
      });
    return () => {
      active = false;
    };
  }, [enabled, patchSet, dispatch, nonce]);

  const repreview = useCallback(() => {
    setPreview(null);
    setPreviewError(null);
    setNonce((n) => n + 1);
  }, []);

  return { preview, previewError, repreview };
}
