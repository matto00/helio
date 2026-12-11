import { useLayoutEffect, useSyncExternalStore } from "react";

import { PaneSeparator } from "../../../../shared/ui/PaneSeparator";
import type { PaneSizeStore } from "./PaneSizeStore";
import type { PaneId } from "./paneSizeRanges";

interface SpinePaneHandleProps {
  store: PaneSizeStore;
  pane: PaneId;
  orientation: "vertical" | "horizontal";
  label: string;
  controlsId: string;
  /** 1 when moving the handle right/down grows the pane, -1 when it shrinks it. */
  direction: 1 | -1;
  className: string;
}

/** One pane's resize handle (HEL-2033, design.md D5). It subscribes to that pane's snapshot only, so a committed size
 *  re-renders the handle and nothing else; a drag frame never reaches React. */
export function SpinePaneHandle({
  store,
  pane,
  orientation,
  label,
  controlsId,
  direction,
  className,
}: SpinePaneHandleProps) {
  const snapshot = useSyncExternalStore(
    store.subscribe,
    () => store.snapshot(pane),
    () => store.snapshot(pane),
  );
  // A handle for a pane that appears later (a step is selected, the Output section opens) measures it on mount.
  useLayoutEffect(() => store.refresh(), [store]);
  // A handle that unmounts mid-drag must not leave the store previewing (the window-resize clamp would stop).
  useLayoutEffect(() => () => store.release(pane), [store, pane]);
  return (
    <PaneSeparator
      className={className}
      orientation={orientation}
      label={label}
      controlsId={controlsId}
      value={snapshot.applied}
      min={snapshot.min}
      max={Math.max(snapshot.max, snapshot.applied)}
      rangeMax={snapshot.max}
      direction={direction}
      getStartValue={() => store.startValue(pane)}
      onPreview={(px) => store.preview(pane, px)}
      onCommit={(px) => store.commit(pane, px)}
      onCancel={() => store.cancel()}
      onReset={() => store.reset(pane)}
    />
  );
}
