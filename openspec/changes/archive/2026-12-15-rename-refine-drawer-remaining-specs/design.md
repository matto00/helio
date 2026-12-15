## Context

The Refine surface is `frontend/src/features/dashboards/ui/RefinementDialog.tsx`: the shared `BottomSheet` over `Modal`,
a native `<dialog>` titled "Refine with AI". HEL-2032 (595f6804e) deleted `RefinementChatDrawer`. HEL-2066 settled the
current name in specs: "the refinement dialog".

A case-insensitive grep for "drawer" over `openspec/specs` at a894a79a1 finds 20 lines in 9 capabilities. 7 mean the
Refine drawer, 13 do not. The live specs change only when Delivery runs `openspec archive`.

## Goals / Non-Goals

**Goals:** after archive the same grep finds exactly the 13 kept lines of D3; every requirement keeps its meaning.

**Non-Goals:** any code, test, e2e or `DESIGN.md` edit; any requirement whose behaviour text is out of date (D3).

## Decisions

### D1. Plain MODIFIED blocks

HEL-2066 found that the archive refuses a MODIFIED block that drops a scenario title. None of the 7 mentions here is in
a requirement or scenario title, so each requirement is copied whole from the live spec and only the line below changes.

| Capability | Live line | Change |
| --- | --- | --- |
| tier-gated-assistant-access | 137 | refinement drawer -> refinement dialog |
| patch-set-apply | 293, 346 | refinement drawer -> refinement dialog |
| motion-primitives | 95 | refinement chat drawer -> refinement dialog |
| conversational-refinement | 141-142 | refinement drawer -> refinement dialog |
| loading-state-pattern | 124-125 | refinement drawer's progress row -> refinement dialog's progress indicator |
| keyboard-shortcut-declarations | 129-130 | example dropped (D2) |

Each renamed sentence is true of the running code: the dialog shows the server's message (`errorCopyFor` default),
fades only under Motion = Subtle (`BottomSheet.css`, `Modal.css`), and shows the accent `Spinner` while a turn is
pending. That spinner sits inside the submit button, so "progress row" would be wrong; "indicator" is the word the
same requirement already uses for the whole list.

### D2. keyboard-shortcut-declarations: drop the example, do not rename it

The scenario says "a modal surface that is not a native dialog, such as the mobile navigation sheet or the refinement
chat drawer". The refinement dialog IS a native dialog (`shared/chrome/shortcuts.ts` says so beside `isOverlayOpen`), so
"refinement dialog" there would state something false. The mobile navigation sheet (`aria-modal="true"` on a portalled
element) is still a true example, and the scenario needs only one. WHEN and THEN keep their meaning.

### D3. Kept mentions (13 lines)

| Capability | Live lines | Why kept |
| --- | --- | --- |
| ask-ui | 105, 111, 112, 158, 162, 163, 171, 180, 192 | The panel ask drawer exists: `features/ask/ui/AskDrawer.tsx`, mounted in `App.tsx` |
| authoring-conversation-state | 99, 103, 105 | Not the Refine drawer: the authoring chat drawer (HEL-397), see below |
| chat-message-rendering | 61 | Names `AuthoringChatDrawer`, not the Refine drawer, see below |

`AuthoringChatDrawer` was removed by HEL-666 (cf2fce39a), so these last 4 lines are stale too, but renaming them to
"refinement dialog" would be wrong and no current name exists:

- `authoring-conversation-state`, requirement "The chat surface SHALL render a multi-turn thread and hand off to the
  existing review UI on an explicit action", describes a UI with no successor component. That is a requirement wrong
  about today's behaviour, not a wording fix. It is offered as follow-up triage at Delivery.
- `chat-message-rendering`: HEL-2043, in flight, removes the whole requirement. Editing it here would collide with that
  change, so this one does not touch the capability.

### D4. Code and doc text that still says "drawer" for the Refine dialog (listed, not changed)

`DESIGN.md:1600`; `frontend/src/features/dashboards/README.md:11`; `features/dashboards/types/refinement.ts:4`;
`features/dashboards/types/authoring.ts:34`; `shared/chrome/MobileNavSheet.subtle.css.test.ts:4`;
`features/dashboards/ui/RefinementDialog.test.tsx:183`; `backend/.../patchsets/RefinementPatchSetGate.scala:62`;
`backend/src/test/.../patchsets/RefusalUserTexts.scala:8`.
Comments and prose only, no user-visible string. Left out because the ticket is spec wording only; offered in the same
follow-up triage. Text that names the drawer as a former thing ("former refinement drawer", "kept from the drawer",
`.refinement-drawer` absence assertions), the ask drawer, or the retired `AuthoringChatDrawer` is not part of this list.

## Risks / Trade-offs

- [Another lane changes one of these six requirements before merge, and the archive writes back old text] -> merge
  origin/main before the final gate and again before the auditor; after each merge re-derive the block diff (each delta
  block must differ from the live block only by D1's lines).

## Planner Notes

- Self-approved: D2's dropped example and D1's "progress indicator". Both keep the requirement's meaning; a literal
  rename would have produced a false sentence.
- HEL-2043's spec deltas touch `assistant-proposal-outcomes`, `chat-message-rendering` and `proposal-review-summary`:
  no overlap with the six capabilities here.
