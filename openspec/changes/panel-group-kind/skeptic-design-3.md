## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD cda3da4d7b9011456ac4f2ae9c6ac235d8b16f0f. The change dir is untracked, so this review covers the
planning artifacts only: ticket.md, proposal.md, design.md, tasks.md, prototype-measurements.md and the four spec
deltas. I checked them against the live tree.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/panel-group-kind/HEL-2028`.
  I read lane-constraints.md in full. I started no servers and read no env files.
- **Migration number:** after `git fetch`, `git ls-tree origin/main` shows V156 as the highest migration, so V157 is still free.
- **Round-2 CR 1 (`editToStored` collision): resolved in substance.**
  - D5 now rejects a gesture whose stored conversion collides: it snaps back and stages nothing.
  - It states the three properties I asked for: untouched stored coordinates are unchanged; the gesture item's
    forward-mapped position equals the drop point; the staged layout passes the `LayoutValidator` check
    (`services/panels/LayoutValidator.scala` exists).
  - It names the counterexample, and tasks 0.2 and 6.4 carry it.
  - The false round-trip claim is gone. The "moving a group re-draws pushed items at their stored positions" consequence
    is now stated as intended.
  - I hand-checked two multi-column drops (a spanning item dropped under a grown group, and a drop into a display gap
    below a pushed item). Under the POC shift rule, the inverse placed both consistently.
- **Round-2 CR 2 (adoption drops pending edits): option (b) was chosen, but the mechanism it relies on does not exist
  as described.** See CR 1 below.
- **Round-2 non-blocking notes:** both are addressed.
  - An arrangement-only PATCH now skips membership validation (D3, last line).
  - The narrow-width minimum gap is stated as an accepted consequence (D5).
- **Flush plumbing in the tree:**
  - `usePanelUpdatesFlush.ts:55` declares `export type LayoutFlush = (() => void) | null`, and `flushAndReset: () => void` (:48).
  - `SaveStateContext.ts:5-7` has `registerFlush: (fn: (() => void) | null)` and `flush: () => void`.
  - `useLayoutSave.ts` `persistLayout` (:242-310) discards the save's promise (`void dispatch(updateDashboardLayout(...))`).
  - When the same layout is already in flight, `persistLayout` returns with no handle at :247-252
    (`inFlightLayoutRef.current` holds a layout, not a promise).
  - So no flush in the tree can be awaited.
- **Panel delete route:** `PanelRoutes.scala:105-106` uses `ServiceResponse.runNoContent(panelService.delete(...))`, so
  it answers 204 with no body.
- **Class-4 re-baseline** (`useLayoutSave.ts` :206-212 and the header): it takes the store's layout/version pair. Once
  nothing is pending, adopting a membership response is lossless, as D3 now claims.

### Verdict: REFUTE

One load-bearing defect and one spec/design contradiction. Both are narrow, and everything else is sound.

### Change Requests

1. **D3 / task 5.3: specify the awaitable flush. The "existing flush" D3 cites cannot be awaited.**
   - D3 says the client "flushes the pending layout save and awaits it (`useLayoutSave`'s existing flush; a failed flush
     aborts the membership write)". No such flush exists:
     - every flush surface returns `void`;
     - `persistLayout` discards the PATCH promise;
     - when a save of the same layout is already in flight (the 30 s autosave tick or Save now), `persistLayout` returns
       at once and gives nothing to wait on.
   - Built literally, "call the flush, then send the membership write" sends both requests at the same time. If the
     membership write reaches the dashboard row lock first, the layout PATCH gets a 409 and a rebase, the membership
     response is adopted as a class-4 re-baseline, and the user's drag is lost or a "changed elsewhere" toast appears.
     That is exactly the failure D3 says may never happen.
   - The race only occurs when the timing lines up, so the 9.4 e2e can pass while the defect ships.
   - Revise D3 and 5.3 to state:
     - (a) the flush contract: a promise-returning layout flush, for example `LayoutFlush = (() => Promise<"ok" | "failed">) | null`,
       that resolves after the PATCH settles. When a save of the same layout is already in flight, it waits for that
       save, so `persistLayout` must keep the in-flight promise and not only the layout. With nothing pending, it
       resolves at once.
     - (b) what counts as failed: a rejected save, and a fulfilled-but-not-adopted 409 rebase that leaves the layout
       still pending.
     - (c) how `GroupConfigEditor` (detail modal) and the add-panel "Group" picker reach it, for example an async
       `flushLayout` on `SaveStateContext` or a new context. Today the flush lives only in `PanelGrid`'s hook and on the
       void Save-now slot.
   - Add a jest case to 9.3 that fails without the await: a membership write starts while a layout save of the same
     layout is still in flight, and the membership request must not be sent until that save resolves.

2. **The spec and the design disagree on the group-delete response.**
   - The `panel-group-type` spec ("Members leave the grid layout and return to it") says: "Every response to a write
     that changes membership SHALL carry the dashboard's new layout and layout version".
   - Deleting a group changes membership, but `DELETE /api/panels/:id` answers 204 with no body
     (`PanelRoutes.scala:106`). D3 instead has the client refetch the dashboard after a group delete.
   - An implementer could either add a body to DELETE (a contract change no schema delta covers) or follow D3.
   - Revise the spec sentence to cover only the group create and the membership-changing config PATCH. Add a separate
     sentence saying a group delete stays 204 and the client refetches the dashboard after the awaited flush.

### Non-blocking notes

- **Silent snap-back:** a D5 stored-collision rejection looks to the user like dropping into visibly free space and
  bouncing back with no explanation. This is acceptable for slice 1, but an inline hint ("this spot overlaps a panel
  pushed down by a group") would be kinder. At minimum, record it as a known UX edge in the design.
- **Concurrent group delete:** D2's lock sequence names create, update and batch only. A group delete re-appends its
  members, so it should take the same order (group row and member rows by id, then the dashboard row). Today a
  concurrent delete only fails safe: a G2 create that still sees A in G answers 400. One line in D2 would close it.
- **Scope:** the scope is still large. The cycle-1 backend split in the Risks section is the right plan.
