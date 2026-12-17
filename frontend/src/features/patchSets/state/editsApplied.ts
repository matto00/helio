// HEL-2043 (evaluation-8 CR4): a screen that holds its own copy of what a patch set edits (Home's summary and shelf) subscribes
// here while it is mounted; `refreshListsForEdits` calls `notifyEditsApplied` once per apply and per Undo. Nothing mounted, nothing
// to do: an unmounted Home causes no request.
const listeners = new Set<() => void>();

export function subscribeEditsApplied(listener: () => void): () => void {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

export function notifyEditsApplied(): void {
  for (const listener of [...listeners]) listener();
}
