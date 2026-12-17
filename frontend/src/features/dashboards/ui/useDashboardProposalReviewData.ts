import { useEffect, useMemo, useRef } from "react";

import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import {
  createNameIndex,
  entriesFromProposal,
  mergeNameIndexes,
  type NameIndex,
} from "../../../shared/resourceNames";
import { selectStoreNameIndex } from "../../../shared/resourceNames/storeNameIndex";
import {
  fetchAllOutputs,
  selectAllOutputs,
  selectAllOutputsStatus,
} from "../../pipelines/state/outputsSlice";
import type { DashboardProposal } from "../types/proposal";
import type { ReviewOutput } from "./ProposalReviewBody";

export interface DashboardProposalReviewData {
  outputsById: Record<string, ReviewOutput>;
  outputsStatus: "idle" | "loading" | "succeeded" | "failed";
  nameIndex: NameIndex;
}

/** What a dashboard proposal review needs to name what it references (HEL-2042 D2a, moved out of the page by HEL-2043 so
 *  the in-conversation card and the page share it): the workspace's Outputs from the store's all-Outputs list, loaded
 *  once when idle and only while `enabled` (an applied, rejected or replaced card issues no request), the load status
 *  (so "not found" is claimed only after the list has loaded and a failed load can be said), and a name index of the
 *  proposal's own names merged over the store's. */
export function useDashboardProposalReviewData(
  proposal: DashboardProposal | null | undefined,
  enabled = true,
): DashboardProposalReviewData {
  const dispatch = useAppDispatch();
  const storeOutputs = useAppSelector(selectAllOutputs);
  const outputsStatus = useAppSelector(selectAllOutputsStatus);
  const storeIndex = useAppSelector(selectStoreNameIndex);
  const requested = useRef(false);

  useEffect(() => {
    if (!enabled || !proposal || outputsStatus !== "idle" || requested.current) return;
    requested.current = true;
    void dispatch(fetchAllOutputs());
  }, [enabled, proposal, outputsStatus, dispatch]);

  const outputsById = useMemo<Record<string, ReviewOutput>>(() => {
    const map: Record<string, ReviewOutput> = {};
    for (const output of storeOutputs) map[output.id] = { name: output.name };
    return map;
  }, [storeOutputs]);

  const nameIndex = useMemo(
    () =>
      mergeNameIndexes(
        createNameIndex(entriesFromProposal("dashboard", proposal ?? null)),
        storeIndex,
      ),
    [proposal, storeIndex],
  );

  return { outputsById, outputsStatus, nameIndex };
}
