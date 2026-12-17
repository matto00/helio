# HEL-2179: Undo says "Undone." when some edits in the patch set failed or were not attempted

## Description

When you undo an applied assistant patch set, the server can answer 200 while some edits come back as `failed` or `notAttempted`. The toast still says "Undone.", so the user believes every change was reverted when some were not.

**Expected**

The message reflects what actually happened. When every edit was undone, it says so. When some edits were not undone, it says plainly which ones (by name, never internal kinds or ids, matching HEL-2176's wording rules) and that the rest were undone.

## Acceptance criteria

- A test that fails on current main: an undo response with a `failed` or `notAttempted` edit shows a message that does not claim a full undo.
- The same holds in the assistant conversation and on the review page.
- No user-facing text shows internal kinds or ids.

## Origin

origin_kind: followup
origin_ticket: HEL-2176 (merged 4255c8995; archived change `openspec/changes/archive/2026-12-17-output-edit-undo-readable/`).
Cited site: `frontend/src/features/patchSets/ui/undoToast.ts` ignores per-edit statuses.
Labels: Follow-up, Bug. Priority: Medium. Project: Helio — Platform Readiness.
