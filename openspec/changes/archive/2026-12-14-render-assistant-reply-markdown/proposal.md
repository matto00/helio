## Why

The assistant answers in markdown, but `MessageTurn` prints its text verbatim, so replies show stray `**`, `#` and
pipe-table syntax instead of formatting (HEL-2040).

## What Changes

- Assistant (non-user) message bubbles render their text as GitHub-flavoured markdown: headings, lists, bold, italics,
  inline code, fenced code blocks, links and tables.
- Links use the markdown panels' URL rule (`resolveMarkdownUrl`): unsafe schemes are neutralised; an external link
  opens in a new tab with `rel="noopener noreferrer"`. Images are never fetched from a reply; raw HTML is not rendered.
- User message bubbles stay plain text, unchanged.
- Code blocks and tables scroll horizontally inside the bubble; the chat column never widens (390 px and 1280 px).
- Styling uses DESIGN.md tokens in both themes.
- The markdown renderer stays out of the entry chunk (HEL-512): it loads on demand, showing the plain text meanwhile,
  and a conversation of markdown replies still opens at its latest message (HEL-2039).
- Every surface that renders `MessageTurn` (the chat page and the refinement dialog) gets the same treatment, including
  a reply recovered by converse polling (HEL-2038).

## Capabilities

### New Capabilities

_None._

### Modified Capabilities

- `chat-message-rendering`: adds a requirement that assistant turns render sanitised markdown with contained overflow,
  while user turns stay plain text.

## Non-goals

- Streaming or incremental markdown rendering; syntax highlighting of code blocks.
- Changing the markdown panel or insight renderers' behaviour.
- Images in assistant replies (shown as their alt text only).
- Any backend or API change.

## Impact

- Frontend only: `features/assistant/ui/MessageTurn.tsx` and `.css`, a new lazily loaded assistant markdown view,
  jest tests and one Playwright spec. No dependency added (`react-markdown`, `remark-gfm` already present).
