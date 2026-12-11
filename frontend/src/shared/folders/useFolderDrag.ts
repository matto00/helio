import { useState, type DragEvent, type HTMLAttributes } from "react";

const UNFILED_KEY = "__unfiled__";

/** Drag-to-move for a foldered list (HEL-2035; HTML5 drag, the pattern of `tabs/ui/useTabDrag.ts`). An item's props make
 *  it draggable; a folder header, a folder group or the Unfiled group becomes a drop target through `targetProps`.
 *  Touch has no HTML5 drag, so the "Move to" row action stays the keyboard and phone path.
 *  The dragged id is held in state (not only in `dataTransfer`), so a drop of something that did not start here is
 *  ignored. */
export function useFolderDrag(onDrop: (itemId: string, folderId: string | null) => void) {
  const [dragId, setDragId] = useState<string | null>(null);
  const [overKey, setOverKey] = useState<string | null>(null);

  const keyOf = (folderId: string | null) => folderId ?? UNFILED_KEY;

  function itemProps(itemId: string): HTMLAttributes<HTMLElement> {
    return {
      draggable: true,
      onDragStart: (event: DragEvent<HTMLElement>) => {
        event.dataTransfer?.setData("text/plain", itemId);
        if (event.dataTransfer) event.dataTransfer.effectAllowed = "move";
        setDragId(itemId);
      },
      onDragEnd: () => {
        setDragId(null);
        setOverKey(null);
      },
    };
  }

  function targetProps(folderId: string | null): HTMLAttributes<HTMLElement> {
    const key = keyOf(folderId);
    return {
      onDragOver: (event: DragEvent<HTMLElement>) => {
        if (dragId === null) return;
        event.preventDefault();
        if (event.dataTransfer) event.dataTransfer.dropEffect = "move";
        if (overKey !== key) setOverKey(key);
      },
      onDragLeave: () => {
        if (overKey === key) setOverKey(null);
      },
      onDrop: (event: DragEvent<HTMLElement>) => {
        if (dragId === null) return;
        event.preventDefault();
        const id = dragId;
        setDragId(null);
        setOverKey(null);
        onDrop(id, folderId);
      },
    };
  }

  return {
    itemProps,
    targetProps,
    /** True while a dragged item is over this drop target. */
    isOver: (folderId: string | null) => overKey === keyOf(folderId),
    /** True while an item is being dragged. */
    dragging: dragId !== null,
    draggedId: dragId,
  };
}
