# HEL-2066: Rename the two refinement-chat scenario titles that still say "drawer"

## Description

HEL-2032 replaced the Refine drawer with the ask dialog. Two scenario titles in the archived refinement-chat-surface
spec still say "drawer".

## Acceptance criteria

- [ ] The live spec under `openspec/specs/` uses the current name ("dialog") in those two titles.
- [ ] Searching `openspec/specs` for "drawer" in that capability finds nothing.

## Premise validation (orchestrator, 2026-12-13)

Verdict minor-staleness (`.concertino/runs/HEL-2066/evidence/premise-validation.md`). The capability is
`openspec/specs/refinement-chat-surface/`. It has three stale headers, not two: the requirement title
"The refinement drawer SHALL target the currently-open dashboard" and the two scenario titles
"A completed turn keeps the drawer open for a follow-up" and "Closing the drawer or the review page without accepting
leaves everything unchanged". It also has two intentional negations HEL-2032 added ("No side drawer SHALL open",
"no side drawer is present"), which acceptance criterion 2 covers too.
