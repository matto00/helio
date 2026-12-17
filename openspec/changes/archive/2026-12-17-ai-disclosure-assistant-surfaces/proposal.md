## Why

Anthropic's Usage Policy (effective Dec 8, 2026) requires consumer-facing chatbots to disclose that users are talking
to AI, at least at the start of each chat session or in the product interface. Helio's assistant and "Refine with AI"
conversations say nothing of the kind today, and AI output elsewhere (panel answers, insights, AI pipeline steps)
carries no label. This blocks the public release.

## What Changes

- A new shared `AiNotice` component holds the one wording in two forms: a full sentence for the start of a
  conversation, and a short "AI-generated" label for AI output elsewhere.
- The assistant (Ctrl+J drawer and the chat page) shows the sentence at the start of every conversation, including a
  new, empty one. "Refine with AI" shows the same sentence at the top of its dialog.
- "Ask about this panel" answers, insight panels (including the public share viewer) and the AI pipeline step editors
  show the short label.
- No modal, no consent step, nothing repeated per message. The terms of service are unchanged: section 5 "AI features"
  already covers AI-generated output (proof in design.md).

## Capabilities

### New Capabilities

- `ai-disclosure`: where and how Helio tells users that content comes from an AI model.

### Modified Capabilities

(none)

## Impact

- Frontend only: `shared/ui` (new component + CSS), the assistant conversation panel, `RefinementDialog`,
  `AskAnswerCard`, `InsightPanelBody`, `AiStepCostDisclosure`. Jest and one Playwright spec.
- No backend, schema, API or migration change. No legal-text change.

## Non-goals

- Changing terms.html or privacy.html.
- Labelling each assistant message, or rows produced by AI pipeline steps in tables/live output.
- Naming Anthropic or the model in the disclosure (the policy does not require it).
