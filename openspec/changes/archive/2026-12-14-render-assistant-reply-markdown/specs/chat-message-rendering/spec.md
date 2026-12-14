## ADDED Requirements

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
