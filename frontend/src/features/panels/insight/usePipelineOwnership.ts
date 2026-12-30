import { useEffect, useState } from "react";
import { isCancel } from "axios";

import { useAppSelector } from "../../../hooks/reduxHooks";
import { registerSessionReset } from "../../../shared/session/sessionReset";
import { getPipelineById } from "../../pipelines/services/pipelineService";

/** HEL-1744 D7 -- whether the signed-in user owns the insight's PIPELINE (never the Output's creator: an editor can create
 *  an Output, and renders are charged to the pipeline owner). Reads `Pipeline.ownerId` from the pipelines slice when it is
 *  loaded, else one cached `GET /api/pipelines/:id` per pipeline id. A 403/404/error (a dashboard-only viewer cannot read
 *  the pipeline) resolves to `false`; a public viewer passes `null` and never makes a request. `enabled: false` (the answer cannot change
 *  what is shown) skips the request too. Returns `undefined` while an enabled lookup is still pending. */
const ownerByPipeline = new Map<string, Promise<string | null>>();

export function resetPipelineOwnership(): void {
  ownerByPipeline.clear();
}

// HEL-1634: the answer depends on the caller (a 403 is cached as "not the owner"), so it is per session.
registerSessionReset("pipelineOwnership", {
  covers: ["features/panels/insight/usePipelineOwnership.ts#ownerByPipeline"],
  reset: resetPipelineOwnership,
});

function pipelineOwner(pipelineId: string): Promise<string | null> {
  let pending = ownerByPipeline.get(pipelineId);
  if (!pending) {
    pending = getPipelineById(pipelineId).then(
      (p) => p.ownerId ?? null,
      (error: unknown) => {
        // HEL-2276: a cancelled read is no answer, so it is not kept for the session.
        if (isCancel(error)) ownerByPipeline.delete(pipelineId);
        return null;
      },
    );
    ownerByPipeline.set(pipelineId, pending);
  }
  return pending;
}

export function usePipelineOwnership(
  pipelineId: string | null,
  enabled = true,
): boolean | undefined {
  const userId = useAppSelector((state) => state.auth?.currentUser?.id ?? null);
  const knownOwner = useAppSelector((state) => {
    if (pipelineId === null) return undefined;
    const slice = state.pipelines;
    if (slice?.currentPipeline?.id === pipelineId) return slice.currentPipeline.ownerId ?? null;
    return slice?.items?.find((p) => p.id === pipelineId)?.ownerId;
  });
  const [fetched, setFetched] = useState<{ pipelineId: string; ownerId: string | null } | null>(
    null,
  );

  useEffect(() => {
    if (!enabled || pipelineId === null || knownOwner !== undefined) return;
    let cancelled = false;
    void pipelineOwner(pipelineId).then((ownerId) => {
      if (!cancelled) setFetched({ pipelineId, ownerId });
    });
    return () => {
      cancelled = true;
    };
  }, [enabled, pipelineId, knownOwner]);

  if (pipelineId === null || userId === null) return false;
  if (knownOwner === undefined && fetched?.pipelineId !== pipelineId) {
    // Not looked up yet: `undefined` while a lookup is due (so a caller can hold its state), else not the owner.
    return enabled ? undefined : false;
  }
  const ownerId = knownOwner !== undefined ? knownOwner : (fetched?.ownerId ?? null);
  return ownerId !== null && ownerId === userId;
}
