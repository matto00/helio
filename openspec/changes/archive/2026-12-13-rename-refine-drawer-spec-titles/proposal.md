## Why

HEL-2032 replaced the "Refine with AI" side drawer with the ask's dialog (desktop) and bottom sheet (phone), but the
`refinement-chat-surface` spec still names the removed drawer in one requirement title, two scenario titles and two
negations. A reader of the spec is told about a surface that no longer exists.

## What Changes

- Rename the requirement "The refinement drawer SHALL target the currently-open dashboard" to say "dialog".
- Retitle the scenarios "A completed turn keeps the drawer open for a follow-up" and "Closing the drawer or the review
  page without accepting leaves everything unchanged" to say "dialog". Their requirements are re-added under a
  reworded title, because the archive refuses a MODIFIED block that drops a current scenario name.
- Reword the two negations in "Refine with AI opens in the ask's dialog presentation" ("No side drawer SHALL open",
  "no side drawer is present") so they keep asserting that no side surface opens without using the removed name.
- No behaviour, code, schema or test changes.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `refinement-chat-surface`: the titles and wording above; every requirement keeps its behaviour.

## Non-goals

- "drawer" in other capabilities (`ask-ui`, `tier-gated-assistant-access`, `patch-set-apply`, `motion-primitives`,
  `keyboard-shortcut-declarations`, `authoring-conversation-state`, `loading-state-pattern`, `conversational-refinement`,
  `chat-message-rendering`). The ticket is scoped to this capability; the rest is offered as follow-up triage.
- Any frontend, e2e or test change.

## Impact

Spec text only: `openspec/specs/refinement-chat-surface/spec.md` after archive. Requirement order inside that file
changes (archive appends re-added and renamed requirements at the end); order carries no meaning.
