## Standing Constraints

- [C1] Red first: write and run the Tests group's failing tests and commit the verbatim red output (.txt) before any
  implementation code; each surface test must be shown red by a mutation that removes the notice.

### Frontend

## 1. Shared component

- [x] 1.1 Add `shared/ui/AiNotice.tsx` + CSS with the conversation and label variants and exported copy constants
- [x] 1.2 Export it from the `shared/ui` barrel; add a one-line `AiNotice` entry to DESIGN.md §6

## 2. Conversation surfaces

- [x] 2.1 `ActiveConversationPanel`: sentence once in the empty/new state and once before the first message
- [x] 2.2 `RefinementDialog`: sentence once at the top of the dialog body

## 3. Short labels

- [x] 3.1 `AskAnswerCard`: "AI-generated" label with the answer
- [x] 3.2 `InsightPanelBody`: label with the rendered insight (public viewer inherits)
- [x] 3.3 `AiStepCostDisclosure`: append `AI_STEP_RESULT_NOTE` to the existing cost sentence in the same `<p>`

### Tests

## 4. Tests

- [x] 4.1 Jest: `AiNotice` renders both variants as visible, accessible text
- [x] 4.2 Jest: assistant panel shows the sentence once (empty state and multi-message conversation)
- [x] 4.3 Jest: Refine with AI shows the sentence once across several turns
- [x] 4.4 Jest: Ask answer and rendered insight show `AI_GENERATED_LABEL` (not the not-rendered state); both AI step
  editors show `AI_STEP_RESULT_NOTE` once
- [x] 4.5 Playwright: assistant + Refine sentence at 390 and 1280, both themes; a separate 390 px size test
  (composer, message area, Refine field) that runs unchanged on main and on the branch
- [x] 4.6 Record the surface-inventory check and the main-vs-branch 390 px numbers in the evidence `measurements.md`
