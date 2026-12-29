// HEL-2283: says how a read of a source (a preview or a refresh) went, for whoever on the page needs to look again. A provider's grant can
// read as usable until a read finds out that it was revoked, or that its account can't open the source (HEL-2293).

/** A failed read; `message` is the server's own text, absent when no answer came. */
export interface SourceReadFailure {
  message?: string;
}

/** `null`: there is no failed read any more (a read worked, or what failed was cleared). */
type Listener = (failure: SourceReadFailure | null) => void;

const listeners = new Set<(sourceId: string, failure: SourceReadFailure | null) => void>();

function report(sourceId: string, failure: SourceReadFailure | null): void {
  listeners.forEach((listener) => listener(sourceId, failure));
}

export function reportSourceReadFailed(sourceId: string, message?: string): void {
  report(sourceId, { message });
}

export function reportSourceReadCleared(sourceId: string): void {
  report(sourceId, null);
}

/** Answers the unsubscribe. */
export function onSourceRead(sourceId: string, listener: Listener): () => void {
  const own = (read: string, failure: SourceReadFailure | null) => {
    if (read === sourceId) listener(failure);
  };
  listeners.add(own);
  return () => {
    listeners.delete(own);
  };
}
