export interface MockConnection {
  push: (eventName: string, data: string) => void;
  close: () => void;
}

/** HEL-1174: one fixture per `runs/latest` reconcile call this pipeline's `connect()` makes,
 *  consumed in order by call index; `null` (or running past the end of the array) means "no runs
 *  yet" (404) for that specific call. Absent entirely (the default) means every reconcile call
 *  sees 404. */
export interface LatestRunFixture {
  id: string;
  status: "succeeded" | "failed" | "dry_run" | "queued" | "running";
  rowCount?: number;
}

/** HEL-1174: `connect()` now awaits `reconcile()` (its own `fetch` + `.json()` round trip) before
 *  its `run-events` `fetch` call, one more microtask hop than before this ticket. Flushing a
 *  generous, fixed number of microtasks (rather than counting the exact chain length, which would
 *  be brittle to the next internal `await` this file adds) is deterministic here — no fake timers
 *  or real I/O are involved, only already-resolved `Promise.resolve(...)` mocks settling. */
export async function flushMicrotasks(times = 8): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
  }
}
