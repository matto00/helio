# HEL-2136: Rename the stale Refine "drawer" wording in the remaining OpenSpec capabilities

## Description

HEL-2032 replaced the Refine drawer with a dialog, and HEL-2066 fixed the wording in `refinement-chat-surface`. Other live specs still say "drawer" for it: tier-gated-assistant-access, patch-set-apply (2 mentions), motion-primitives, keyboard-shortcut-declarations and conversational-refinement. Three more mention a drawer that may be a different surface and need checking: authoring-conversation-state (3), loading-state-pattern and chat-message-rendering.

## Acceptance criteria

- Every mention that means the removed Refine drawer is renamed to the current name, through an OpenSpec change with strict validate clean.
- Mentions of a drawer that still exists are left alone, and the change lists each one with why it is kept.
- Read HEL-2066's archived change first: openspec 1.10.0 refuses a MODIFIED block that drops a scenario title, and HEL-2066 records what works instead.
- A grep before and after is recorded.
