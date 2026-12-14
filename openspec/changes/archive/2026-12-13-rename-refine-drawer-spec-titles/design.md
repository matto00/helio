## Context

`openspec/specs/refinement-chat-surface/spec.md` (last changed by HEL-2032, 595f6804e) still names the removed side
drawer in five places: the requirement title on line 10, the scenario titles on lines 23 and 37, and the negations on
lines 55 and 67. HEL-2032's own delta (`openspec/changes/archive/2026-12-10-refine-in-ask-dialog/specs/`) MODIFIED the
first three requirements' bodies but kept their titles, because the archive tool matches on them. The shipped UI is
`frontend/src/features/dashboards/ui/RefinementDialog.tsx`, so "dialog" is the current name.

The live spec changes only when Phase 3 runs `openspec archive`, so the delta in this change is the whole fix.

## Goals / Non-Goals

**Goals:** after archive, `grep -n -i drawer openspec/specs/refinement-chat-surface/spec.md` finds nothing, and every
requirement keeps its behaviour and every scenario its WHEN/THEN.

**Non-Goals:** "drawer" in any other capability (see proposal Non-goals); any code, test or e2e change.

## Decisions

### D1. Requirement title: RENAMED

"The refinement drawer SHALL target the currently-open dashboard" becomes "The refinement dialog SHALL ...". Its
scenario has no "drawer", so a RENAMED entry is enough and its body is untouched.

### D2. Retitled scenarios: REMOVED + ADDED under a reworded requirement title

Probed with openspec 1.10.0 in a detached worktree of 00b548cf4 (removed afterwards):

- MODIFIED with the scenario retitled fails strict validate and archive: "MODIFIED ... omits scenario(s) the current
  spec still has ... archive refuses to drop them" (`specs-apply.js` `findMissingCurrentScenarios`; no flag skips it).
  This is the HEL-2093 trap.
- RENAMED requirement + MODIFIED under the new name fails the same way (the check follows the rename).
- REMOVED + ADDED under the same title fails: "Requirement present in both ADDED and REMOVED".
- REMOVED + ADDED under a slightly reworded title validates strictly and archives, leaving no "drawer" in the
  file.

So "A successful turn SHALL hand off to the existing patch-set review UI on explicit action only" is re-added as
"... to the patch-set review UI ..." (drops "existing", which only meant "the review UI that already existed in 2026-08"),
and "Nothing is written until the user accepts in patch-set review" as "Nothing SHALL be written until ...". Bodies and
the untouched sibling scenario are copied byte for byte. Hand-editing the live spec was rejected (driver brief: go
through a proper change).

### D3. The two negations: MODIFIED, "side drawer" to "side sheet"

HEL-2032 added "No side drawer SHALL open" and "no side drawer is present" on purpose: they assert the old surface is
gone. Acceptance criterion 2 ("finds nothing") covers them. Deleting the negation loses an assertion; keeping it fails
the criterion. "side sheet" keeps the assertion (no surface slides in from the window's edge) without the removed name, and avoids
overloading Helio's "panel" (dashboard panels).
Scenario titles in this requirement are unchanged, so MODIFIED is accepted. The e2e (`e2e/hel2032-refine-in-ask-dialog.spec.ts`)
asserts against the DOM, not spec text, so nothing else changes.

### D4. Order

Archive appends renamed and re-added requirements at the end of the file. Requirement order carries no meaning; the
probe output reads coherently.

## Risks / Trade-offs

- [The fold re-adds two requirements whose titles differ only cosmetically] → REMOVED entries state the reason and
  "Behaviour is unchanged", so the archived change records why.
- [Another lane changes this capability before merge] → Merge main before the final gate; re-run strict validate and
  the archive probe after the merge.

## Planner Notes

- Self-approved: the extra requirement-title rename (D1) and the negation rewording (D3) are within acceptance
  criterion 2. The ticket's "two titles" was an undercount (premise-validation.md, minor-staleness).
- Self-approved: other capabilities' "drawer" mentions stay out of scope; offered as follow-up triage at Delivery.
