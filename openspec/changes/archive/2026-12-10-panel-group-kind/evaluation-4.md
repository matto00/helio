## Evaluation Report — Extra round after cycle 3 (evaluation-4.md, targeted re-evaluation)

Reviewed HEAD `a4be9f9ab6e5be666a5247232cbaf40be22f573a`. Base `cda3da4d7b9011456ac4f2ae9c6ac235d8b16f0f`, resolved live. Scope: the
`5910c3788..a4be9f9ab` delta (2 commits), which addresses evaluation-3's single change request.

Evidence directory: `/home/matt/Development/helio/.concertino/runs/HEL-2028/evidence/.concertino/scratch/HEL-2028/`.

### Gates I ran myself (fresh)

| Gate | Result |
| -- | -- |
| `npm run lint` / `format:check` / `typecheck` | pass |
| frontend jest (3 workers, lane DB) | 1139 suites / 11686 tests pass (2 new) |
| both HEL-2028 e2e specs (2 workers, lane DB, DEV_PORT 7460) | 7/7 pass, including "a staged drag survives adding a member" (the flush still waits for a real pending save) |
| `sbt testFull` | not re-run: this delta has no backend change; cycle 2's 8-shard run (12,800 pass, 0 fail) stands |
| file length | `useLayoutSave.ts` grows by 4 lines, still under 400; nothing else grows |

### Phase 1: Spec Review — PASS

evaluation-3 CR1 is resolved.
- **The fix** (`useLayoutSave.ts:247-252`): `persistLayout` now returns the cached promise only while a save is in flight
  (`inFlightLayoutRef.current !== null`), else `Promise.resolve("ok")`. That is design D3's "nothing pending resolves `"ok"` at
  once".
- **The cycle-3 behaviour is unchanged.** A still-unsaved edit never reaches this branch, since its layout differs from the
  baseline, so it still answers `"failed"`. The three cycle-3 tests stay green.
- **Running-app repro** (light, 1440, fresh lane servers). This is the same scenario that failed in evaluation-3: a page-level
  XHR shim made exactly one `PATCH /api/dashboards/:id/update` fail.
  1. Edit layout, then Tidy layout, then Save now. The app logged the forced failure, the "Failed to save dashboard layout."
     toast and the `GET /api/dashboards` re-sync. "Save now" was gone (nothing pending).
  2. Add panel, then Group, pick 2 panels, then Create. The app sent `POST /api/panels`, then re-read the panel list. No refusal
     message appeared, and the step closed.
  3. The new "After failed save" card is drawn (`eval4-after-failed-save-create.png`). The server's panel list holds a `group`
     with 2 members.

  The only console error was the forced 404 itself.

The open items recorded in earlier reports are unchanged, and none blocks:
- task 9.7 (MCP read), judged covered by the export path;
- the 16:10 media slot for media-left/right;
- the 512 px markdown-member cap.

### Phase 2: Code Review — PASS

The change is minimal and commented, and it targets the root cause (a settled promise returned as if a save were in flight). The
2 new tests (`DesktopPanelGrid.layoutConflict.test.tsx`, a non-409 rejection and an invalid-rebase 409) drive the real hook,
thunk and registry. They assert:
- `hasPendingLayout` is false;
- `flushLayoutNow()` resolves `"ok"`;
- `updatePanelGroup` is fulfilled with exactly one PATCH.

`red-run-cycle3b.txt` records both tests red against the pre-fix code ("Expected ok, Received failed"). That red run is also the
mutation evidence for this guard.

### Phase 3: UI Review — PASS

As in Phase 1: the failed-save repro now creates the group, and the 7 e2e checks cover both themes and the phone degrade.

### Overall: PASS

### Non-blocking Suggestions

- The skipped "still saving" wording: when an edit made during an in-flight save makes a group write stop, the message "could not
  be saved" is slightly inaccurate. A softer copy would help. This is cosmetic.
- The drag handle on stored groups is still named "Move <title> story".

### Process notes

- I started and stopped my own servers (`STOPPED ports=7460,10367`). I deleted my throwaway user by exact id (`buildUserDeleteSql`,
  count 0 after) and removed my cookie jar. The shared browser is on `about:blank`. I ran no shell pipes on test runs.
