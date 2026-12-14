# HEL-2040: Render markdown in assistant replies

## Description

The assistant often answers in markdown (lists, bold, headings, links, tables), but the chat shows it as plain text, so
replies are full of stray asterisks and pound signs.

## Acceptance criteria

- [ ] Assistant replies render markdown: headings, lists, bold and italics, inline code and code blocks, links and tables.
- [ ] Links open safely, following the same rules as markdown panels.
- [ ] Your own messages stay plain text.
- [ ] Long code blocks and wide tables scroll inside the message instead of stretching the chat.
- [ ] Styling matches the rest of the app in light and dark themes.

## Agent notes (from the ticket)

- `frontend/src/features/assistant/ui/MessageTurn.tsx` renders text as `<p className="message-turn__text">{text}</p>`.
- `react-markdown` and `remark-gfm` are already dependencies, used by `features/panels/ui/MarkdownPanel.tsx` and
  `features/panels/insight/InsightMarkdownView.tsx`; reuse `markdownUrls.ts` for link handling.

## Driver brief additions (claims to verify)

- Overflow containment checked at 390 px and 1280 px; styling per DESIGN.md compared against the running app in both
  themes.
- Red first: jest for rendering and link safety, an e2e for overflow containment at 390 px, with mutations. No real
  model calls: seed or stub transcripts.
- HEL-2039 (66ae4a2a2): a conversation with markdown replies must still open at its latest message (late growth is now
  real). HEL-2038 (ac5ad0d1b): a reply recovered by converse polling must render markdown too.
- Any file this PR creates or grows past ~400 lines is split in this PR (assistantConversationsSlice.ts is at 392).
