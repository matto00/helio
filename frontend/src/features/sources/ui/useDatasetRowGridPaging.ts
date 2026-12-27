import { useCallback, useRef, type RefObject } from "react";

import {
  fetchDatasetRowsPage,
  fetchDatasetSchemaThunk,
  popCursorStack,
  pushCursorStack,
} from "../state/datasetRowsSlice";
import { getSessionEpoch } from "../../../shared/session/sessionEpoch";
import type { DatasetRowsSourceState } from "../state/datasetRowsShared";
import type { AppDispatch } from "../../../store/store";
import type { useDatasetRowGridState } from "./useDatasetRowGridState";

type GridState = ReturnType<typeof useDatasetRowGridState>;

/** Refresh, Prev, Next and the load banner's Retry. A failed request is recorded and shown by the slice (HEL-2286),
 *  so nothing here reports one; the pager only moves once its page has arrived. */
export function useDatasetRowGridPaging({
  dispatch,
  sourceId,
  state,
  focusActiveCell,
  setBannerError,
  gridContainerRef,
  prevButtonRef,
  nextButtonRef,
  addRowButtonRef,
}: {
  dispatch: AppDispatch;
  sourceId: string;
  state: DatasetRowsSourceState | undefined;
  focusActiveCell: () => void;
} & Pick<
  GridState,
  "setBannerError" | "gridContainerRef" | "prevButtonRef" | "nextButtonRef" | "addRowButtonRef"
>): {
  handleRefresh: () => Promise<unknown>;
  handlePrev: () => void;
  handleNext: () => void;
  handleRetryLoad: () => void;
  loadBannerRef: RefObject<HTMLDivElement | null>;
} {
  const loadBannerRef = useRef<HTMLDivElement>(null);
  const cursorStack = state?.cursorStack;
  const nextCursor = state?.nextCursor;
  const failedDuring = state?.rowsError?.during;

  const handleRefresh = useCallback(() => {
    const cursor = cursorStack?.[cursorStack.length - 1];
    // A failed reload after a saved row stays `after-add`: the row is still added and the count still unknown.
    const during = failedDuring === "after-add" ? failedDuring : "load";
    setBannerError(null);
    return Promise.all([
      dispatch(fetchDatasetRowsPage({ sourceId, cursor, during })),
      dispatch(fetchDatasetSchemaThunk({ sourceId })),
    ]);
  }, [dispatch, sourceId, cursorStack, failedDuring, setBannerError]);

  const loadPrev = useCallback(() => {
    const stack = cursorStack ?? [undefined];
    if (stack.length <= 1) return null;
    // skeptic-final-2.md CR-D: when Prev becomes disabled as a result of its own press, move focus to Next or the grid.
    const willDisablePrev = stack.length - 1 <= 1;
    return dispatch(
      fetchDatasetRowsPage({ sourceId, cursor: stack[stack.length - 2], during: "prev" }),
    )
      .unwrap()
      .then(() => {
        dispatch(popCursorStack({ sourceId }));
        setBannerError(null);
        if (willDisablePrev) {
          if (nextCursor !== undefined) nextButtonRef.current?.focus();
          else focusActiveCell();
        }
      })
      .catch(() => undefined);
  }, [dispatch, sourceId, cursorStack, nextCursor, focusActiveCell, nextButtonRef, setBannerError]);

  // Uses the CURRENT page's already-known `nextCursor` rather than re-fetching the page on screen to learn it again.
  const loadNext = useCallback(() => {
    if (nextCursor === undefined) return null;
    const startEpoch = getSessionEpoch();
    return dispatch(fetchDatasetRowsPage({ sourceId, cursor: nextCursor, during: "next" }))
      .unwrap()
      .then((result) => {
        // HEL-1634: a page that arrives after a sign-out must not touch the next user's cursor stack.
        if (startEpoch !== getSessionEpoch()) return;
        dispatch(pushCursorStack({ sourceId, cursor: nextCursor }));
        setBannerError(null);
        // skeptic-final-2.md CR-D: Next is only known to be disabled once the new page arrived. `requestAnimationFrame`
        // runs after the commit that enables Prev.
        if (result.page.nextCursor === undefined) {
          requestAnimationFrame(() => prevButtonRef.current?.focus());
        }
      })
      .catch(() => undefined);
  }, [dispatch, sourceId, nextCursor, prevButtonRef, setBannerError]);

  const handlePrev = useCallback(() => void loadPrev(), [loadPrev]);
  const handleNext = useCallback(() => void loadNext(), [loadNext]);

  // HEL-2286 D4: repeat what failed; if there is no such page any more, reload the one on screen. The Retry button is
  // gone after a success and was disabled while it ran, so focus is put back, but only if it fell to `<body>`.
  const handleRetryLoad = useCallback(() => {
    const repeated =
      failedDuring === "next" ? loadNext() : failedDuring === "prev" ? loadPrev() : null;
    void (repeated ?? handleRefresh()).then(() => {
      requestAnimationFrame(() => {
        const active = document.activeElement;
        if (active !== null && active !== document.body) return;
        const target =
          loadBannerRef.current?.querySelector<HTMLElement>("button") ??
          gridContainerRef.current?.querySelector<HTMLElement>('td[tabindex="0"]') ??
          addRowButtonRef.current;
        target?.focus();
      });
    });
  }, [failedDuring, loadNext, loadPrev, handleRefresh, gridContainerRef, addRowButtonRef]);

  return { handleRefresh, handlePrev, handleNext, handleRetryLoad, loadBannerRef };
}
