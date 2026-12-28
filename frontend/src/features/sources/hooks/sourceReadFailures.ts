// HEL-2283: says that a read of a source (a preview or a refresh) failed, for whoever on the page needs to look again. Twitch's grant can
// read as usable until a read finds out that it was revoked.

const listeners = new Set<(sourceId: string) => void>();

export function reportSourceReadFailed(sourceId: string): void {
  listeners.forEach((listener) => listener(sourceId));
}

/** Answers the unsubscribe. */
export function onSourceReadFailed(sourceId: string, listener: () => void): () => void {
  const own = (failed: string) => {
    if (failed === sourceId) listener();
  };
  listeners.add(own);
  return () => {
    listeners.delete(own);
  };
}
