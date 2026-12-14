# chat-message-rendering Specification

## Purpose
Real, DESIGN.md-compliant message rendering for HEL-659's chat surface — role-based turn bubbles,
per-tool-call progress indication, a streaming-capable text component, and a proposal hand-off
affordance into the existing dashboard/patch-set review pages.

## Requirements

### Requirement: Message turns render with role-based visual differentiation
`ActiveConversationPanel` SHALL render each transcript turn's role visually distinctly — user turns
and assistant turns SHALL use different alignment and surface/accent treatment, per DESIGN.md's
token set, rather than one undifferentiated card style.

#### Scenario: A user turn and an assistant turn render with distinct treatment
- **WHEN** a loaded transcript contains both a `user` turn and an `assistant` turn
- **THEN** the two render with visually distinct alignment and background/border treatment, both
  built from DESIGN.md tokens (no hardcoded colors)

### Requirement: Each tool call in the transcript is individually visible
A `tool_use` content block in the transcript SHALL render as its own distinct progress-indicator
row (naming the tool and a compact view of its input), and its paired `tool_result` SHALL render as
a collapsed, human-readable summary — never raw JSON dumped inline, and never a single global
indicator standing in for multiple distinct tool calls. Every tool the assistant can call SHALL
have a tool-specific verb in `ToolCallIndicator`'s verb map, rather than falling back to the
generic "Calling" label.

#### Scenario: Multiple tool calls in one turn each render distinctly
- **WHEN** a transcript turn contains two `tool_use` blocks (e.g. one `find` and one `get_resource`)
- **THEN** two distinct progress-indicator rows render, each naming its own tool

#### Scenario: A tool result renders as a collapsed summary, not raw JSON
- **WHEN** a `tool_result` block's `content` is a large JSON string
- **THEN** the rendered summary is a short, human-readable line behind a disclosure toggle, not the
  raw JSON string displayed inline

#### Scenario: A failed tool call renders with error-intent styling
- **WHEN** a `tool_result` block has `isError: true`
- **THEN** its rendering uses DESIGN.md's error-intent tokens, visually distinct from a successful
  result

#### Scenario: A test_connection call renders with a tool-specific verb
- **WHEN** a transcript turn contains a `tool_use` block whose `name` is `test_connection`
- **THEN** the progress-indicator row shows a tool-specific verb (e.g. "Verifying connection"),
  not the generic "Calling" fallback

### Requirement: A streaming-text component exists, tested against mock incremental data
The frontend SHALL provide a `StreamingText` component capable of revealing text incrementally with
a visible in-progress affordance (e.g. a cursor), verified in tests against scripted mock chunk
sequences. This ticket does not wire it to any live data source.

#### Scenario: Incremental chunks reveal in order
- **WHEN** `StreamingText` is given a scripted sequence of text chunks
- **THEN** the rendered text reflects each chunk in order, with an in-progress affordance visible
  until the sequence completes

### Requirement: A completed propose_* tool call offers a hand-off into its existing review page
The active conversation panel SHALL offer a "Review proposal" action when a transcript contains a
successful `propose_dashboard` or `propose_patch_set` tool result, navigating to that proposal
type's existing review page and passing the parsed proposal via router state, exactly matching the
mechanism `AuthoringChatDrawer` already uses. When the successful tool is `propose_pipeline` or
`propose_combined` (which have no existing review page), the panel SHALL show an informational,
non-navigating notice instead of a broken or silent link.

#### Scenario: A successful propose_dashboard result offers a working review hand-off
- **WHEN** a transcript contains a successful `propose_dashboard` tool result
- **THEN** a "Review proposal" action is shown, and activating it navigates to the dashboard
  proposal review page with the parsed `DashboardProposal` in router state

#### Scenario: A successful propose_patch_set result offers a working review hand-off
- **WHEN** a transcript contains a successful `propose_patch_set` tool result
- **THEN** a "Review proposal" action is shown, and activating it navigates to the patch-set review
  page with the parsed `PatchSet` in router state

#### Scenario: A pipeline or combined proposal shows an honest limitation, not a broken link
- **WHEN** a transcript contains a successful `propose_pipeline` or `propose_combined` tool result
- **THEN** an informational notice is shown stating no review page exists yet for that proposal
  type, with no navigation action offered

### Requirement: An unresolved tool call renders a cut-short indicator, not a stuck loading state
A `tool_use` content block with no paired `tool_result` in the persisted transcript SHALL render a
distinct "cut short" treatment, never the same indeterminate/in-progress appearance a genuinely
pending call would use. This is the hop-cap-exhausted case — Claude requested a tool call the loop
never executed.

#### Scenario: A dangling tool_use from a hop-cap-exhausted turn renders as cut short
- **WHEN** a transcript's last turn contains a `tool_use` block with no corresponding `tool_result`
- **THEN** `ToolCallIndicator` renders a "cut short" treatment for that block, distinct from its
  normal in-progress or completed states

### Requirement: A turn signals when the assistant asked a follow-up or hit the hop cap
`MessageTurn`/`ActiveConversationPanel` SHALL render a distinct visual treatment for the most
recently completed assistant turn when the converse response's `hopBudgetExhausted` or
`searchedWithNoResults` field is `Some(true)`, or its `stopReason` is `failure_budget` or `input_budget` — driven by
that explicit signal, never inferred by matching the turn's text content.

#### Scenario: A hop-cap-exhausted turn renders with a distinct treatment
- **WHEN** a converse response's `hopBudgetExhausted` field is `Some(true)`
- **THEN** the resulting assistant turn renders with a visually distinct "Couldn't finish in one go"
  treatment, not the same styling as a normal completed answer

#### Scenario: The ceiling fallback bubble shows the server message, never a hop count
- **WHEN** a converse response's `hopBudgetExhausted` is `Some(true)` and the last turn has no text
- **THEN** the fallback bubble renders the response's `stopMessage`, or a generic fallback text when it is absent,
  and no fixed number of lookups or hops is shown anywhere

#### Scenario: A failure-budget stop renders a note
- **WHEN** a converse response's `stopReason` is `failure_budget`
- **THEN** the stop message bubble carries the note "Stopped after repeated errors"

#### Scenario: An input-budget stop renders a note
- **WHEN** a converse response's `stopReason` is `input_budget`
- **THEN** the stop message bubble carries the note "Stopped: conversation too long"

#### Scenario: A no-results turn renders with a distinct treatment
- **WHEN** a converse response's `searchedWithNoResults` field is `Some(true)`
- **THEN** the resulting assistant turn renders with a visually distinct "asking a follow-up"
  treatment, not the same styling as a normal completed answer

#### Scenario: A normal completed turn is unaffected
- **WHEN** a converse response has `hopBudgetExhausted` and `searchedWithNoResults` absent or
  `Some(false)` and no early `stopReason`
- **THEN** the resulting assistant turn renders with its existing, undecorated treatment

### Requirement: Assistant turns render sanitised markdown; user turns stay plain text
A message turn whose role is not `user` SHALL render its text as GitHub-flavoured markdown, so headings, ordered and
unordered lists, bold, italics, inline code, fenced code blocks, links and tables appear formatted rather than as raw
markdown syntax. A `user` turn SHALL render its text verbatim as plain text, with markdown syntax shown literally.
Rendering SHALL be safe: link URLs SHALL pass the same URL rule markdown panels use, so a `javascript:`, `vbscript:`
or `data:` link never becomes an active link; an `http`/`https` link SHALL open in a new browsing context with
`noopener` and `noreferrer`; an image in a reply SHALL NOT be fetched (its alt text is shown instead); raw HTML in a
reply SHALL NOT be rendered as HTML. A fenced code block or a table wider than the bubble SHALL scroll horizontally
inside the bubble, and SHALL NOT widen the bubble, the transcript or the page. While the markdown renderer is loading,
the turn SHALL show its text as plain text, and once rendered a conversation SHALL still rest at its latest message.

#### Scenario: An assistant reply renders its markdown
- **WHEN** an assistant turn's text contains a heading, a list, bold and italic text, inline code, a fenced code block,
  a link and a GFM table
- **THEN** the bubble contains the corresponding heading, list, emphasis, code, preformatted block, link and table
  elements, and none of the raw `#`, `**` or `|` syntax is shown as text

#### Scenario: A user message stays plain text
- **WHEN** a user turn's text is `**not bold** # not a heading`
- **THEN** the bubble shows exactly that text, with no strong or heading element

#### Scenario: An unsafe link is neutralised and an external link opens safely
- **WHEN** an assistant reply contains `[a](javascript:alert(1))` and `[b](https://example.com)`
- **THEN** `a` is not an active link to a `javascript:` URL, and `b` links to `https://example.com` with
  `target="_blank"` and a `rel` containing `noopener` and `noreferrer`

#### Scenario: Images and raw HTML in a reply are not rendered
- **WHEN** an assistant reply contains `![chart](https://example.com/x.png)` and `<img src=x onerror=alert(1)>`
- **THEN** no `img` element is rendered and no request is made for either URL

#### Scenario: Wide content scrolls inside the bubble on a phone and a desktop
- **WHEN** an assistant reply contains a code block with a 300-character line and a 12-column table whose cells each hold an unbroken
  20-character token, viewed at
  390 px and at 1280 px wide
- **THEN** the code block and the table each scroll horizontally inside the bubble, the bubble stays within the
  transcript's width, and the page has no horizontal overflow

#### Scenario: A conversation of markdown replies opens at its latest message
- **WHEN** a conversation whose replies are markdown is opened
- **THEN** once the markdown has rendered, its latest message and the composer are in view

#### Scenario: A reply recovered after a cut-off converse renders markdown
- **WHEN** a converse request is cut off and the reply is recovered by polling the conversation
- **THEN** the recovered assistant reply renders its markdown like any other assistant turn
