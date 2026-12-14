import { useEffect, useLayoutEffect, useRef, type RefObject } from "react";

/** How close to the end (px) still counts as "at the bottom" for following new content. */
export const NEAR_BOTTOM_PX = 96;

function scrolls(overflowY: string): boolean {
  return overflowY === "auto" || overflowY === "scroll" || overflowY === "overlay";
}

/** The nearest ancestor whose COMPUTED overflow-y scrolls (by style, never by whether it overflows right now: a short
 *  conversation does not overflow yet and must still bind to the page container). */
function resolveContainer(root: HTMLElement): HTMLElement {
  for (let el = root.parentElement; el; el = el.parentElement) {
    if (scrolls(getComputedStyle(el).overflowY)) return el;
  }
  return (document.scrollingElement as HTMLElement | null) ?? document.documentElement;
}

interface StickState {
  root: HTMLElement | null;
  container: HTMLElement | null;
  observer: ResizeObserver | null;
  pinned: boolean;
  lastTop: number;
  lastHeight: number;
  openedKey: string | null;
  onScroll: () => void;
}

function newState(): StickState {
  const state: StickState = {
    root: null,
    container: null,
    observer: null,
    pinned: true,
    lastTop: 0,
    lastHeight: 0,
    openedKey: null,
    onScroll: () => {
      const el = state.container;
      if (!el) return;
      const top = el.scrollTop;
      const height = el.scrollHeight;
      const distance = height - el.clientHeight - top;
      if (distance <= NEAR_BOTTOM_PX) state.pinned = true;
      else if (top < state.lastTop && height >= state.lastHeight) state.pinned = false;
      state.lastTop = top;
      state.lastHeight = height;
    },
  };
  return state;
}

function bind(state: StickState, container: HTMLElement) {
  if (state.container === container) return;
  state.container?.removeEventListener("scroll", state.onScroll);
  container.addEventListener("scroll", state.onScroll, { passive: true });
  state.container = container;
}

function detach(state: StickState) {
  state.observer?.disconnect();
  state.observer = null;
  state.container?.removeEventListener("scroll", state.onScroll);
  state.container = null;
  state.root = null;
}

function scrollToEnd(state: StickState) {
  if (!state.root) return;
  const container = resolveContainer(state.root);
  bind(state, container);
  container.scrollTop = container.scrollHeight - container.clientHeight;
  state.lastTop = container.scrollTop;
  state.lastHeight = container.scrollHeight;
}

function attach(state: StickState, root: HTMLElement) {
  state.root = root;
  bind(state, resolveContainer(root));
  state.lastTop = state.container?.scrollTop ?? 0;
  state.lastHeight = state.container?.scrollHeight ?? 0;
  if (typeof ResizeObserver === "undefined") return;
  state.observer = new ResizeObserver(() => {
    if (!state.root) return;
    if (state.pinned) scrollToEnd(state);
    else if (state.container) state.lastHeight = state.container.scrollHeight;
  });
  state.observer.observe(root);
}

/**
 * HEL-2039 "stick to the latest message" for the active conversation panel. The scroll container is the nearest
 * scrolling ancestor of `rootRef` (the page's `.app-content`, or the quick launcher's modal body). When `openKey`
 * (the id of the loaded conversation, `null` while loading) changes to a conversation not opened before the last
 * change, the container is brought to its true end, and a ResizeObserver on the panel root keeps it there while
 * content below grows late, until the reader scrolls up away from the bottom; scrolling back near the bottom
 * re-pins. A new turn therefore follows only a pinned reader.
 *
 * Pin state changes only on a real upward move of the reader (`scrollTop` fell while the content did not shrink) or
 * a return near the bottom, never because the content changed size between this hook's write and its scroll event.
 * A same-id reload (id, null, id) is not an open: it neither re-pins nor scrolls.
 */
export function useStickToBottom(
  rootRef: RefObject<HTMLElement | null>,
  openKey: string | null,
): void {
  const stateRef = useRef<StickState | null>(null);

  useLayoutEffect(() => {
    stateRef.current ??= newState();
    const state = stateRef.current;
    const root = rootRef.current;
    if (root !== state.root) {
      detach(state);
      if (root) attach(state, root);
    }
    if (openKey !== null && state.openedKey !== openKey) {
      state.openedKey = openKey;
      state.pinned = true;
      scrollToEnd(state);
    }
  });

  useEffect(
    () => () => {
      if (stateRef.current) detach(stateRef.current);
    },
    [],
  );
}
