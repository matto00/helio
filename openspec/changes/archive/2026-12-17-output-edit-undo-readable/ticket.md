# HEL-2176: Undo after an applied patch that edits an Output shows a raw developer error

## Description

After an assistant patch that edits an Output has been applied, pressing Undo shows a raw developer message instead of
undoing the change or explaining why it can't: "no undo path for target.kind 'output'". Main behaves the same, so
HEL-2043 didn't introduce this. It surfaced during that ticket's final review.

## Expected

Undo either reverts the Output edit, or, if Output edits can't be undone, the Undo control isn't offered and the user
sees a plain explanation.

## Acceptance criteria

* A test reproduces the raw message on current main and fails before the fix.
* Undo after an applied Output-editing patch either restores the Output's previous settings or is clearly unavailable
  with readable text.
* No user-facing text shows internal kinds such as `target.kind`.

## Origin

origin_kind: followup
origin_ticket: HEL-2043 (evidence: `openspec/changes/archive/2026-12-17-assistant-proposals-in-conversation/`,
`skeptic-final-4.md` item 1, which saw it for Output `update` and Output `delete`).

## Driver constraints (binding, summarised; full brief in the main checkout's `.concertino/scratch/driver/prompts/p2176.txt`)

* Reproduce the raw message on main 9b00c2019 and COMMIT the raw red runner output (.txt) before implementation.
* design.md carries both options (restore vs unavailable-with-plain-text) with cost; a new or changed API contract means
  choose unavailable-with-plain-text.
* List every place the raw kind text can surface (other kinds, helio-mcp, the review page and the in-conversation card),
  each as fixed or checked.
* Prove it in the running app (StrictMode on) as well as in jest. No migration expected (V167 reserved if needed).
* Keep out of HEL-1875's files (AiNotice, ActiveConversationPanel, RefinementDialog, AskAnswerCard, InsightPanelBody,
  AiStepCostDisclosure). Merge from main before the final gate. Any file created or grown past ~400 lines is split here.
