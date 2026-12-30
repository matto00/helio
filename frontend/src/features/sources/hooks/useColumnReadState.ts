// HEL-2321 D6a: what the edit form shows about a source's column reads. The kept outcome is shown by the form that is open when it
// arrives, or by the next one opened; once a form has shown it and closed, the next one drops it.

import { useEffect, useId } from "react";

import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import { columnOutcomeDismissed, columnOutcomeSeen } from "../state/columnReadsSlice";

export function useColumnReadState(sourceId: string) {
  const dispatch = useAppDispatch();
  const formId = useId();
  const entry = useAppSelector((s) => s.columnReads.entries[sourceId]);
  const stale = entry?.seenBy !== undefined && entry.seenBy !== formId;
  const unseen = entry?.outcome !== undefined && entry.seenBy === undefined;

  useEffect(() => {
    if (stale) dispatch(columnOutcomeDismissed(sourceId));
    else if (unseen) dispatch(columnOutcomeSeen({ sourceId, formId }));
  }, [dispatch, sourceId, formId, stale, unseen]);

  return { running: entry?.running?.by, outcome: stale ? undefined : entry?.outcome };
}
