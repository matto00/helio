# HEL-2171: Deleting a panel with unsaved edits blocks saving every other panel, and a reload loses their edits

## Description

If you edit two panels and then delete one before saving, the other panel's edit can never be saved. Every save fails, and a reload loses the edit.

**Steps**

1. Change the title of panels A and B. Do not save.
2. Delete panel A with its own Delete action.
3. Press Save now.

**What happens**

* The save answers 404 and the page says "Failed to save panel changes."
* Save now and the next auto-save send the same batch and fail again. A new edit on B does not help.
* After a reload, B shows its old title, with no message.

**Expected**

Deleting a panel drops its own unsaved edits. Edits on other panels save normally.

## Acceptance criteria

* After the steps above, B's new title is saved by the next save.
* Deleting a panel through an applied change set has the same result.
* If the delete fails, the panel's unsaved edits are kept.
* A test fails without the fix.

## Agent notes

* Found while evaluating HEL-2043 (evaluation-7). It reproduces with no assistant involved and is also on main.
* Checked on main at 1d61c7815: `deletePanel.fulfilled` in `frontend/src/features/panels/state/panelsLifecycleCases.ts` clears the panel, its interaction state and its cross-filter, but not its entry in `pendingPanelUpdates`. `usePanelUpdatesFlush.ts` then sends that id in `POST /api/panels/updateBatch`, which answers 404 for the whole batch.
* Also consider a panel deleted by another client: the same batch would fail. Decide whether the client drops an id that the server no longer knows.
* Re-checked at origin/main 2a037e2bb (orchestrator premise validation, 2026-12-17): unchanged by HEL-2043 / HEL-1566.
