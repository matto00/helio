## Why

HEL-2032 replaced the "Refine with AI" side drawer with a dialog (a bottom sheet on phones), and HEL-2066 renamed it in
`refinement-chat-surface`. Six other live specs still name the removed drawer, so a reader is told about a surface that
no longer exists.

## What Changes

- Say "refinement dialog" instead of "refinement drawer" / "refinement chat drawer" in five capabilities (six mentions).
- `loading-state-pattern`: the dialog's "progress row" is now its "progress indicator", because the dialog shows the
  spinner inside its submit button, not in a row.
- `keyboard-shortcut-declarations`: drop the refinement drawer as an example of a modal surface that is NOT a native
  dialog. The dialog that replaced it is a native dialog, so a plain rename would make the sentence false. The mobile
  navigation sheet stays as the example.
- No requirement changes meaning. No code, schema or test changes.
- `design.md` lists every "drawer" mention that is kept, with the reason.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `tier-gated-assistant-access`, `patch-set-apply`, `motion-primitives`, `conversational-refinement`,
  `loading-state-pattern`, `keyboard-shortcut-declarations`: wording only, as above.

## Non-goals

- `ask-ui`: its ask drawer still exists.
- `authoring-conversation-state` and `chat-message-rendering`: they mean the authoring chat drawer that HEL-666 removed,
  not the Refine drawer (see design.md D3).
- Code comments and `DESIGN.md` text that still say "drawer" (listed in design.md D4).

## Impact

Spec text only: six files under `openspec/specs/` after archive.
