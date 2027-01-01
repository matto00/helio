/** HEL-517: "a pipeline run just ended", as seen by a run stream this page already has open. The alert inbox reads
 *  its count sooner on it; no stream is opened for it. */

const listeners = new Set<() => void>();

export function onRunFinished(listener: () => void): () => void {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

export function reportRunFinished(): void {
  listeners.forEach((listener) => listener());
}
