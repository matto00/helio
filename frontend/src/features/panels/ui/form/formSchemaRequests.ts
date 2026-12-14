// HEL-2113 — one in-flight schema request per key, shared by overlapping mounts of the same form panel.
//
// React.StrictMode (the dev build only) mounts, unmounts and remounts every effect in one commit, so a panel's schema
// effect used to start its request twice. The remount's `acquire` lands while the first request is still in flight
// and joins it. Only in-flight sharing, never a settled-result cache: the entry is dropped the moment the request
// settles (so a later dashboard load, a Retry and a failure are never served from here), and it is dropped when its
// last subscriber releases and none re-acquires within the same microtask turn (so a request that never settles
// cannot outlive the panels that asked for it; `httpClient` sets no timeout). A dropped entry is never revived.
//
// The module builds no URLs: callers pass the request in as `start`.

import { registerSessionReset } from "../../../../shared/session/sessionReset";

interface Entry<T> {
  promise: Promise<T>;
  refs: number;
}

const entries = new Map<string, Entry<unknown>>();

// An in-flight schema belongs to the signed-in user (HEL-1634): sign-out drops every entry, so the next principal's
// mount never joins the previous one's request. A handle held across the reset stays safe (see `release`).
registerSessionReset("formSchemaRequests", {
  covers: ["features/panels/ui/form/formSchemaRequests.ts#entries"],
  reset: () => entries.clear(),
});

export interface SchemaRequestHandle<T> {
  promise: Promise<T>;
  /** Gives the subscription back; calling it more than once is a no-op. */
  release: () => void;
}

/** Joins the in-flight request for `key`, or starts one with `start` when there is none. */
export function acquireSchemaRequest<T>(
  key: string,
  start: () => Promise<T>,
): SchemaRequestHandle<T> {
  // The cast is safe: callers use the `dataset:` and `form:` key prefixes, which never overlap, so a key has one T.
  let entry = entries.get(key) as Entry<T> | undefined;
  if (!entry) {
    const created: Entry<T> = { promise: start(), refs: 0 };
    // Only this entry's own settlement deletes it, never a newer entry that took the key's place. Handling both
    // outcomes here also keeps a failed request from surfacing as an unhandled rejection on this branch.
    const drop = () => {
      if (entries.get(key) === created) entries.delete(key);
    };
    created.promise.then(drop, drop);
    entries.set(key, created);
    entry = created;
  }
  const held = entry;
  held.refs += 1;
  let released = false;
  return {
    promise: held.promise,
    release() {
      if (released) return;
      released = true;
      held.refs -= 1;
      if (held.refs > 0) return;
      queueMicrotask(() => {
        if (held.refs === 0 && entries.get(key) === held) entries.delete(key);
      });
    },
  };
}
