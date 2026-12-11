import { useLayoutEffect, useState, type RefObject } from "react";

import { PaneSizeStore, type LiveLayout } from "./PaneSizeStore";

/** HEL-2033 (design.md D5): owns the pane-size store for one `.spine-body`. It returns only the stable store: it holds no
 *  React state, so the layout never re-renders because a pane was resized; the handles subscribe to the store directly.
 *  The stored sizes are applied before first paint and clamped again whenever the page or a pane changes size. */
export function usePaneSizeController(
  bodyRef: RefObject<HTMLElement | null>,
  layout: LiveLayout,
  userId: string | null,
): PaneSizeStore {
  const [store] = useState(() => new PaneSizeStore());
  useLayoutEffect(() => {
    const body = bodyRef.current;
    if (body === null) return;
    return store.attach(body, userId, layout);
    // The layout is applied by the effect below; re-attaching on it would re-read storage.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [store, bodyRef, userId]);
  useLayoutEffect(() => {
    store.setLayout(layout);
  }, [store, layout]);
  return store;
}
