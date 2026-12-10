// HEL-2028: the desktop grid's promise-returning layout flush, held at module level so a thunk can await it WITHOUT the
// function travelling in an action argument (the serializable check refuses functions). A group membership write and a
// group delete both replace the store layout from the server, so a staged drag must be written first; a failed write
// must stop them, or the server's layout would overwrite the unsaved one.

export type LayoutFlushResult = "ok" | "failed";
type RegisteredFlush = () => Promise<LayoutFlushResult>;

let current: RegisteredFlush | null = null;

/** Register the flush (or clear with `null`). Returns a clearer that only clears THIS registration, so an older
 *  grid's cleanup can never remove a newer grid's flush. */
export function setLayoutFlush(fn: RegisteredFlush | null): () => void {
  current = fn;
  return () => {
    if (current === fn) current = null;
  };
}

/** Resolves `"ok"` when nothing is staged, no desktop grid is mounted, or the staged write succeeded. */
export async function flushLayoutNow(): Promise<LayoutFlushResult> {
  if (current === null) return "ok";
  try {
    return await current();
  } catch {
    return "failed";
  }
}

export const LAYOUT_FLUSH_FAILED_MESSAGE =
  "Your layout changes could not be saved, so nothing was changed. Try again.";
