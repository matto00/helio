# HEL-1894: Draft-save refusal notice wording: missing period and repeated subject

## Description

When a pipeline draft save is refused, the notice shows the server's message followed by "Your draft is still here."
Most server DraftDiff 400 messages have no trailing period, so the two run together: "…not a step of the draft Your
draft is still here."

This was already the case before HEL-1542.

Widened 2026-11-30 (owner, from HEL-1895 follow-up triage). The same notice also repeats its subject, e.g.
`Couldn't save Output "X": Output "X": reads.outputs …`. Step refusals have done this since HEL-1542, and since
HEL-1895 Output refusals do too. Fix both wording defects in this ticket.

Origin: follow-up of HEL-1542 (PR matto00/helio#1285), widened from HEL-1895. Priority Low, project Helio v0.12.

## Acceptance criteria

- The notice always ends the server message with exactly one sentence terminator before "Your draft is still here."
  It never doubles one the message already has.
- A jest case covers a message with no trailing period, one that has a period, and one that ends in another
  terminator.
- The notice names its subject (step or Output) once, not twice, for both step and Output refusals. Jest cases cover
  both.
- Visual check of both notice kinds against the running app in both themes.

## Driver constraints (this run)

- Fix client-side unless a probe shows the duplicate comes from the server message shape; a server message change
  must keep schemas/ and CLAUDE.md in step.
- Keep the existing wording ("Couldn't save Output", "Couldn't save step", "Couldn't save: ", "Your draft is still
  here."); only remove the duplication and fix punctuation. NEW user-facing wording is a product call: escalate.
