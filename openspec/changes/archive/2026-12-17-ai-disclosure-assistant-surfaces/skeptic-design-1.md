## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed worktree HEAD 2a037e2bb0029e99ee58ca65fcaa49ba7fb21f43 (main; the change dir is uncommitted).
Cwd guard: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/ai-disclosure-assistant-surfaces/hel-1875`.

### What I verified (with evidence)

- **Policy quote (design.md Context).** I fetched https://www.anthropic.com/legal/aup myself on 2026-12-17 (saved to
  `.concertino/scratch/HEL-1875/skeptic-design-aup.html` in the main checkout). The page shows "Effective Dec 8, 2026"
  (`effectiveDate 2026-12-08`). The text reads: "All consumer-facing chatbots or AI agents that communicate directly
  with external users [must disclose] to users that they are interacting with AI rather than a human. This disclosure
  must be provided at a minimum at the beginning of each chat session or in the product interface. The disclosure does
  not need to identify Anthropic, Claude, or the model used." That matches design.md word for word. "must disclose" is
  split by markup in the HTML, so my line extract shows it as a gap. The ticket's paraphrase is accurate.
- **AC2, terms.** `frontend/terms.html` has section 5 "AI features" (`<section id="ai">`, about lines 119-127), and the
  quoted text is there. `frontend/privacy.html:214` names Anthropic. `src/landing/shellRouting.ts:16` serves `/terms`,
  so this is the live terms page. "Ask about this panel" and "Refine with AI" are not in section 5's list. Refine is a
  form of dashboard drafting, and pinned Ask answers become insights. AC2 is met in substance (see the note below).
- **Surface inventory, checked against the code.**
  - The model-calling backend services are Assistant, Ask, Insight, Refinement, DashboardAuthoring and the AI steps
    (AnalyzeWithAi, GenerateText). ConvertFormat calls no model; its own doc comment says so.
  - Every frontend AI endpoint maps to a listed surface:
    - `/api/assistant-conversations` is the assistant.
    - `/api/refinements` is RefinementDialog.
    - `/api/outputs/:id/ask` is AskPanel.
    - `/api/outputs/:id/insight` is InsightPanelBody.
    - The frontend calls `/api/authoring` only to GET conversations. Drafting reaches the user through the assistant.
  - Model text renders in only two places: `InsightMarkdown` inside InsightPanelBody and AskAnswerCard, and
    MessageTurn inside ActiveConversationPanel and RefinementDialog.
    - The pipeline live-output and preview panes render `InsightNotRenderedState` for insight outputs
      (`LiveOutputRender.tsx:173`, `OutputPreviewPane.tsx:118`), so they show no model text.
    - The public viewer reaches InsightPanelBody through PublicPanelBody, PanelContent and OutputPanelContent:279.
  - Both the Ctrl+J drawer (`QuickLauncherOverlay.tsx:86`) and `/chat` (`ChatPage.tsx:104`) render the same
    `ActiveConversationPanel`. The free-tier state there is an EmptyState with no composer (lines 136-148), so leaving
    the sentence out of that state is sound.
  - The inventory is complete. I found no surface it misses.
- **D2 is feasible.** The transcript has no scroll region of its own (`ActiveConversationPanel.tsx:109-112`, and
  `.active-conversation-panel__transcript` is a plain flex column). The page scrolls, so a sentence before the first
  message scrolls away with the history. The empty state (lines 173-181) is where the new-conversation sentence goes.
- **Spec conflicts.**
  - `openspec validate ai-disclosure-assistant-surfaces --strict` printed "Change 'ai-disclosure-assistant-surfaces'
    is valid".
  - The cost-disclosure requirement in `pipeline-ai-step-authoring/spec.md:65-90` only adds requirements, so adding
    words to that hint breaks none of them.
  - `ask-ui/spec.md:52` ("never show a model, token count or cost") still holds with an "AI-generated" label.
  - `insight-panel/spec.md:71` says a public viewer "SHALL see only the render or the not-yet-rendered state". The
    label is part of the render state, so it does not conflict, but see the note below.
- **Size.**
  - Current line counts: ActiveConversationPanel 331, RefinementDialog 192, InsightPanelBody 242, AskAnswerCard 164,
    AiStepCostDisclosure 24.
  - The design's split rule covers anything that grows past about 400 lines.
- **Scope.** AC1 is covered by tasks 2.1 and 2.2, with tests 4.2, 4.3 and 4.5. AC2 is covered by the proof in
  design.md. The short labels go beyond the two surfaces AC1 names, but the binding brief asks for every surface. No
  backend, schema or API change is needed, so no contract delta is missing.

### Verdict: REFUTE

One decision is underspecified, and two parts of the design contradict each other on it. The fix is a few lines in
design.md, tasks.md and spec.md.

### Change Requests

1. **Specify what the AI pipeline step hint shows, and reconcile D1 with D4.**
   - The current text:
     - design.md D4: "`AiStepCostDisclosure` includes the label wording in its hint".
     - Task 3.3: "label wording in the hint".
     - spec.md: the AI step editors "SHALL show the short text 'AI-generated' from the same shared component".
   - The contradiction:
     - D1 says "No other file hard-codes either string".
     - The hint is a sentence about cost inside a `<p>` (`AiStepCostDisclosure.tsx:15-23`).
     - Unlike the Ask and insight surfaces, the step editor shows no model output. A bare "AI-generated" label on a
       config card makes it unclear what is AI-generated, and that is a visual-judgment problem I would otherwise have
       to refute at the final gate.
   - A competent implementer could take either path:
     - (a) Render `<AiNotice variant="label" />` inline in the paragraph, so the label stands alone.
     - (b) Write a sentence such as "Its results are AI-generated." That hard-codes wording outside AiNotice and
       breaks D1.
   - Pick one, write it into D4, task 3.3 and the spec requirement, and state the exact rendered text. For example,
     AiNotice exports one more constant, such as `AI_STEP_RESULTS_NOTE = "Each row's result is AI-generated."`, or a
     `variant="sentence"`. AiStepCostDisclosure renders it after the cost sentence, and D1's "one wording" rule is
     widened to cover it.
   - Also say what the jest test in 4.4 asserts for this surface: the exact text, and that it comes from the shared
     constant.

### Non-blocking notes

- **D2: say where the sentence sits relative to the live region.**
  - The transcript `div` has `role="log" aria-live="polite"` (`ActiveConversationPanel.tsx:230-235`). D2 says "inside
    the scrolling transcript area" and also "must not sit inside an element that re-announces on every reply".
  - A polite log announces only additions, so either placement works: the log's first child, or a sibling just before
    it (and after the title and "N messages" meta).
  - Choosing one in D2 saves the executor and the evaluator from interpreting it. My preference is a sibling before the
    `role="log"` div, so it can never be read as a new log entry.
  - The sentence disappears during the "Loading conversation…" state (line 182). That is acceptable, but say so, so
    the evaluator does not flag it.
- **Ask about this panel.** The label shows only after an answer arrives. The policy accepts a disclosure "in the
  product interface", and AC1 does not name Ask, so this passes. Even so, grantees (external users) talk to the model
  through Ask. A short "Answers are AI-generated." hint by the question field would disclose before the user asks.
  Worth considering; not required.
- **insight-panel/spec.md:71** reads "only the render or the not-yet-rendered state". One clarifying line in the new
  spec saying the label is part of the render state would stop a strict evaluator from reading it as a conflict.
- **AC2 and the terms list.** Section 5's list omits Ask and Refine by name. Leaving the legal text alone is defensible
  and the brief allows it, but an owner may want both added later. Raise it as MINOR follow-up triage; do not edit
  here.
- **DESIGN.md §6.** Consider adding `AiNotice` to the shared-components list, so future AI surfaces reuse it instead
  of hand-rolling a label.
- **Final gate.** I will judge the label's placement and contrast in small grid panels, story cards and the public
  viewer, in both themes and at 390 px.
