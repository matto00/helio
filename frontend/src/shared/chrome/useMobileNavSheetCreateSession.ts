import { useEffect, useState } from "react";

import type { CreateActionResult } from "../../features/dashboards/hooks/useCreateDashboardAction";
import type { MobileNavSheetItem } from "./mobileNavSheetTypes";

interface CreateSessionParams {
  open: boolean;
  onClose: () => void;
  items: MobileNavSheetItem[];
  createAction: CreateActionResult | null;
  emptyCreateAction: CreateActionResult | null;
}

/** HEL-787 K2 extraction: the contiguous run of `MobileNavSheet` hooks that own the create-session flag
 *  (`attemptFired`) and its two effects. Called at exactly the point the range ran, after the overlay/drag refs
 *  and before the focus effects, so React's hook order is unchanged. */
export function useMobileNavSheetCreateSession({
  open,
  onClose,
  items,
  createAction,
  emptyCreateAction,
}: CreateSessionParams) {
  const isEmpty = items.length === 0;
  // design.md D6 — exactly one create affordance is ever visible: the
  // header action when the list is showing, the empty branch's own CTA slot
  // when it isn't. Sources/pipelines/dashboards set both slots to the SAME
  // hook result (so this is a no-op distinction for them); registry sets
  // only `emptyCreateAction`, so its header action is `null` regardless of
  // `isEmpty` — never rendered, matching D7.
  const activeCreateAction = isEmpty ? emptyCreateAction : createAction;

  // design.md D9 — "a create was fired during this open session" flag,
  // gating whether `activeCreateAction.error` is shown (so a stale failure
  // from an earlier open never resurfaces — spec "A stale failure does not
  // resurface"). `useState`, not a plain ref: it must affect render output
  // (the error/pending presentation), so mutating it needs to schedule a
  // re-render on its own.
  const [attemptFired, setAttemptFired] = useState(false);

  // CR1 (evaluation-1.md) — reset on EVERY `open` transition, not just when
  // opening. The old `if (open)` guard left `attemptFired` uncleared across
  // a close: `App.tsx` recreates `onClose` on every `AppShell` render, so
  // the dismissal effect below re-evaluates far more often than `open`/
  // `attemptFired` actually change, and a stale `true` surviving the close
  // closed the very next open again (a ~14ms open-then-close flash,
  // requiring a second tap). Clearing here unconditionally means the flag
  // can never outlive its session, even for one render.
  useEffect(() => {
    setAttemptFired(false);
  }, [open]);

  // design.md D9 — dismissal timing for whichever create action is
  // currently active, handled uniformly for all four sections without this
  // component ever needing to know which hook backs it: only
  // `useCreateDashboardAction` ever reports `isPending: true` (the three
  // flag-flip hooks never do — their `isPending`/`error` are permanently
  // `false`/`null`), so a single "not pending and no error" check
  // dismisses a flag-flip hook on the very first post-fire pass (its values
  // never actually change, but `attemptFired` flipping true is itself
  // enough to re-run this effect once) while genuinely waiting out
  // dashboards' async create: `handleCreate` calls `setIsPending(true)`
  // synchronously, in the same event-handler tick as this component's own
  // `setAttemptFired(true)` below, so React's automatic batching guarantees
  // `isPending` already reads `true` by the time this effect's FIRST
  // post-fire pass runs — it only dismisses later, when the real
  // `isPending` true -> false transition lands (success), and stays open
  // when that same transition instead carries a non-null `error` (failure).
  //
  // CR1 (evaluation-1.md) — `!open` is load-bearing, not defensive filler:
  // `onClose` is recreated by `AppShell` on every one of its renders (it's
  // an inline closure, not memoized), and `onClose` sits in this effect's
  // own dependency array — so this effect re-evaluates on renders that have
  // nothing to do with `attemptFired`/`isPending`/`error` actually
  // changing, including the render where the sheet has just reopened but
  // the close-effect's `setAttemptFired(false)` (above) hasn't landed yet.
  // Never acting while `!open` means a stale `attemptFired` reread on that
  // race can't call `onClose()` on a session the user just started.
  useEffect(() => {
    if (!open || !attemptFired || activeCreateAction === null) return;
    if (!activeCreateAction.isPending && activeCreateAction.error === null) {
      onClose();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, attemptFired, activeCreateAction?.isPending, activeCreateAction?.error, onClose]);

  return { isEmpty, activeCreateAction, attemptFired, setAttemptFired };
}
