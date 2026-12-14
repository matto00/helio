## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed HEAD `0dae50db422da908ac2898459509d91bcfdaf359`. The planning artifacts are untracked, and this review covers their current on-disk contents.

### What I verified (with evidence)
- **Spawn-cwd guard:** `READY ambient=/home/matt/Development/helio branch=bug/dedupe-form-schema-fetch/HEL-2113`.
- **Files read in full:** lane-constraints.md, ticket.md, proposal.md, design.md, tasks.md, the spec delta, probe.md, workflow-state.md and skeptic-design-3.md.
- **Owner ruling recorded:** workflow-state.md `RESOLVED_ESCALATIONS` holds `dedupe-dev-double`. C1 is retired and C2 is active, and tasks.md says the same.
- **Round 3 CR1 (entry lifetime) is addressed.** D2 arm 2 now specifies `acquire(key, start) -> {promise, release}` with a reference count per key. An entry is deleted when its promise settles, or when its count reaches 0 and is still 0 after a `queueMicrotask`. A deleted entry is never revived. Task 2.1 adds a jest lifetime case for this (unmount while pending, flush, remount, expect a new request), and task 4.1 adds a mutation for it.
- **The timing claim holds in practice.** I ran a scratch jest probe of the planned mechanism against this worktree's React 19 and RTL 16 installs. The file is `/home/matt/Development/helio/.concertino/scratch/HEL-2113/skeptic4/strict.test.js`, and it touched no tracked files. It rendered two components under `React.StrictMode`, each acquiring a never-settling request. Observed order:
  `acquire a=1, acquire b=1, release a=0, release b=0, acquire a=1, acquire b=1, microtask a count=1, microtask b count=1`. Requests started: 2, one per key, so the simulated remount re-joins before the deferred check runs.
- **Test isolation holds without edits (round 3 CR2 is addressed).** In the same probe file, the second test began with the map empty (`entries at start of test 2: 0`). The log shows RTL's auto-cleanup releasing both entries, and each microtask then saw count=0, all before the next test ran. That supports D2's claim that the `FormPanelView.test.tsx:51` never-settling `ds-1` promise cannot leak into the `:59-72` Retry test. The plan's acceptance check is that existing files run unedited, and its fallback is a reset in `jest.setup.ts`, never a test edit. Both are explicit. No form test file uses fake timers (which would fake `queueMicrotask`): grep for `FakeTimers|advanceTimers|runAllTimers` under `ui/form/` and in `FormRenderer.roles.test.tsx` found nothing. The full frontend jest run in task 4.2 covers any indirect renderer.
- **Round 3 CR3 (stale production-first wording) is addressed.** The Goals, D4's first bullet ("Resolved plan, C2", untagged dev-project spec, red at 2 and green at 1, plus one production re-measure) and proposal "What Changes" now agree with C2 and the spec delta. D1 and the arm-0 text in D2 still describe the completed probe and escalation. The "Resolution of the probe" section marks them as history, so a cold reader can tell which plan is current.
- **Refetch semantics (D3) against the current effect:** `FormPanelView.tsx:107-130` has deps `[config.dataSourceId, panelId, isFormOwner, retryToken]` and does not abort on cleanup.
  - Retry is offered only after a failure. A failure settles the entry, which deletes it, so Retry starts a new request. That keeps `FormPanelView.test.tsx:71` (`toHaveBeenCalledTimes(2)`) valid.
  - A change of source or ownership changes the key.
  - A panelId change for the owner re-joins the same `dataset:<sourceId>` request, which returns identical data.
- **Acceptance criteria coverage:**
  - AC1 (find both call sites): probe.md shows StrictMode mount, unmount and remount with identical inputs.
  - AC2 (at most one fetch per load): the spec delta and D3.
  - AC3 (request count red then green on 2+ forms): the untagged e2e plus the StrictMode jest test, both red today at 2 per form.
  - AC4 (owner, editor, counter, deleted source): the existing files run unedited, and the fixture includes a counter form and an editor variant.
  - No API or schema change, so no contract delta is needed.
  - `FormPanelView.tsx` is 289 lines, so the ~400-line rule is not at risk.

### Verdict: CONFIRM

### Non-blocking notes
1. **Guard settle and microtask deletes by entry identity.** Delete only when `map.get(key) === entry`. Otherwise an old hung request that settles after a new load has started for the same key would remove the new in-flight entry. The cost is only an extra request, not wrong data, but it is a one-line guard.
2. **Handle rejection on any promise the module derives.** A bare `promise.finally(() => map.delete(key))` creates a derived promise that rejects unhandled when a schema request fails (the deleted-source path). That shows up as an "Uncaught (in promise)" console error. Use `promise.then(drop, drop)` or attach a `.catch` to the derived promise.
3. **Label the guard tests honestly.** The lifetime case and "Retry after a rejection issues a new request" are green on current code. They are guards, made meaningful by the planned mutations, not red-first tests. The StrictMode count test and the e2e are the red-first proof. The evidence `.txt` should say which is which.
