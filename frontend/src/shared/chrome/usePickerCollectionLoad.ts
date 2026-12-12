import { useEffect } from "react";

import { useIsPhoneShell } from "../../app/shell/useIsPhoneShell";
import { fetchPipelines } from "../../features/pipelines/state/pipelinesSlice";
import { useAppDispatch, useAppSelector } from "../../hooks/reduxHooks";
import type { PickerId } from "./sections";

/** Loads the current picker's collection for the phone item sheet when nothing else has (HEL-2078, covers HEL-2095).
 *  On a cold deep link to `/pipelines/:id` at phone width none of the surfaces that normally dispatch `fetchPipelines`
 *  (the pipelines page, the desktop side list, the command palette) mounts, so the sheet was fed an empty list and
 *  offered "Build your first pipeline" to a user who has pipelines. The fetch is requested only while the collection is
 *  `idle`, so a loaded or loading collection is never requested again, and only at phone width: the desktop side list
 *  already loads its own collection (measured by the deep-link e2e spec). Sources need nothing here: their detail page
 *  loads the list itself. A failed load is not retried by this hook (status `failed`, not `idle`); the sheet then shows
 *  its empty state until another surface refetches. */
export function usePickerCollectionLoad(pickerId: PickerId): void {
  const dispatch = useAppDispatch();
  const phone = useIsPhoneShell();
  const pipelinesStatus = useAppSelector((root) => root.pipelines.status);
  const wantsPipelines = pickerId === "pipelines";

  useEffect(() => {
    if (phone && wantsPipelines && pipelinesStatus === "idle") void dispatch(fetchPipelines());
  }, [dispatch, phone, wantsPipelines, pipelinesStatus]);
}
