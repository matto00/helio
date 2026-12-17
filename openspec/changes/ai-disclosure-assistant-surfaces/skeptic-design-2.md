## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed worktree HEAD 2a037e2bb0029e99ee58ca65fcaa49ba7fb21f43 (same as origin/main; the change dir is uncommitted).
Cwd guard: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/ai-disclosure-assistant-surfaces/hel-1875`.

### What I verified (with evidence)

- **Round-1 change request is resolved.** D1 now defines a third constant, `AI_STEP_RESULT_NOTE = "Each row's result is
  AI-generated."`, and widens the "one wording" rule to cover all three constants. D4 says `AiStepCostDisclosure`
  appends it in the same `<p>`. Task 3.3 says the same. The spec requirement gives the exact text, and its scenario
  says "once". D6 and task 4.4 say both editors render it exactly once. All four artifacts now agree.
  `AiStepCostDisclosure.tsx:14-24` is a single `<p>`, and both `AnalyzeWithAiConfig.tsx:215` and
  `GenerateTextConfig.tsx:101` render it. So one edit covers both editors, as the design assumes.
- **Policy quote.** I fetched https://www.anthropic.com/legal/aup myself on 2026-12-17 and saved it to
  `.concertino/scratch/HEL-1875/skeptic-design-2-aup.html` in the main checkout. With the tags stripped, the text
  reads: "consumer-facing chatbots or AI agents that communicate directly with external users must disclose to users
  that they are interacting with AI rather than a human. This disclosure must be provided at a minimum at the beginning
  of each chat session or in the product interface. The disclosure does not need to identify Anthropic, Claude, or the
  model used." That matches design.md word for word.
- **AC2, terms.** `frontend/terms.html:119-127` is `<section id="ai">` "5. AI features", and it contains the quoted
  sentence about AI output. No legal edit is needed, so the decision to leave the legal text alone stands.
- **D2 matches the code.**
  - `ActiveConversationPanel.tsx` has the empty-state branch (`effectiveId === null`, around line 173), the loading
    branch, and the loaded branch. The loaded branch renders the title, the "N messages" meta, and then the
    `role="log" aria-live="polite"` div. "A sibling immediately before the log" is a single unambiguous slot.
  - The free-tier and failed branches return early and have no conversation. Leaving the sentence out of them, and out
    of the loading state, is correct and now stated.
  - The sidebar's "New chat" reaches the empty branch through `startingNewConversation`. So every new conversation
    shows the sentence above the composer before the first message, which is the strict reading of "the beginning of
    each chat session".
- **D3 matches the code.** `RefinementDialog.tsx:106-109` has the `refinement-dialog__description` paragraph, and the
  thread is a separate block at lines 156-160. "Once at the top of the body" cannot be read as per turn.
- **D4 matches the code.**
  - The final return of `InsightPanelBody.tsx` (lines 217-241) is the only branch that renders model markdown. The
    upsell, notRendered, failed, rendering-without-render, loading and error branches contain none. "Label with the
    rendered insight, not the not-rendered state" maps cleanly onto that.
  - `AskAnswerCard.tsx:109` `<section className="ask-answer">` wraps the answer markdown. AskPanel is mounted from both
    `AskDrawer.tsx:56` and `OutputEditorSheet.tsx:340`, so one card edit covers both Ask entry points.
- **Inventory completeness.** I searched `frontend/src` for model-text renderers (`InsightMarkdown`, `<MessageTurn`,
  `AskAnswerCard`). Each one sits in a surface the table lists: InsightPanelBody, AskAnswerCard,
  ActiveConversationPanel and RefinementDialog. I found nothing missing.
- **Spec validity.** `openspec validate ai-disclosure-assistant-surfaces --strict` printed "Change
  'ai-disclosure-assistant-surfaces' is valid". No `ai-disclosure` capability exists yet in `openspec/specs`, so the
  ADDED-only delta is correct.
- **DESIGN.md.** §6 "Shared components — reuse, don't reinvent" (line 665) is a real list, so the one-line `AiNotice`
  entry in task 1.2 has a home. `frontend/src/shared/ui/index.ts` is the barrel D1 names.
- **Scope and contracts.**
  - AC1 is covered by tasks 2.1 and 2.2, with tests 4.2, 4.3 and 4.5. AC2 is covered by the proof in design.md.
  - The extra short labels come from the binding brief ("every surface"), so they are not drift.
  - There is no API, schema or backend change, so no contract delta is missing. No migration is needed.
- **Placeholders and ambiguity.** I found no TODO or TBD. The only open wording is in D1 ("final copy may be
  tightened"), and it is bounded: the copy must keep "AI" and "AI-generated", use plain words, and be one sentence or
  two short ones. The bound sits in the copy constant, so any change reaches every surface at once. That is acceptable.

### Verdict: CONFIRM

### Non-blocking notes

- **Insight label condition.** The final branch of `InsightPanelBody` also covers "rendering with a stale render" and
  "rendered with a failed-update note". Key the label on `render` being present (next to the `{render && ...}`
  markdown), not on `state.kind === "rendered"`. Otherwise a stale render that is still on screen goes unlabelled.
  The jest test in 4.4 can cover one such case cheaply.
- **Loaded conversations scroll to the bottom.** `useStickToBottom` (lines 109-120) scrolls a loaded conversation to
  its end when it opens. In a long conversation, the sentence before the log is above the fold. That is fine: it is at
  the start of the conversation and was visible when the conversation began. But the Playwright check in 4.5 should
  assert visibility in the viewport for the new/empty state, and for a loaded one assert only DOM order (before the
  log) and presence. Otherwise the check will fail for a reason that is not a defect.
- **The empty state has two texts.** The EmptyState description ("Start a conversation to see it here.") and the
  notice will sit together above the composer. I will judge their spacing and hierarchy at 390 px in both themes at the
  final gate. The notice should read as muted secondary text, not as a second empty-state title.
- **Placement in small insight panels.** I will judge the label's position (above or below the markdown) and its
  contrast in grid panels, story cards, fullscreen and the public viewer at the final gate. Pick one position and use
  it everywhere.
