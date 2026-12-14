## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD 66ae4a2a2b2f28835cbbeec582c7564bd18a7b49. The planning artifacts are untracked in the worktree.
I read ticket.md, proposal.md, design.md, tasks.md, specs/chat-message-rendering/spec.md, skeptic-design-1..3.md and
the lane constraints. I checked them against the live tree myself.

### What I verified (with evidence)

**Round-3 CR1 (`overflow-wrap: anywhere` defeating the table scroller): resolved in substance, not just re-worded.**
- D6 now applies `overflow-wrap: anywhere` only to the prose blocks (`p`, `li`, `h1`-`h6`, `blockquote`). It also
  resets `th, td` to `overflow-wrap: normal`.
- That reset is what matters when a table sits inside an `li`, because the property is inherited. GFM table cells hold
  no `p`, so nothing else re-applies `anywhere` inside a cell.
- The nowrap decision is written down: cells wrap at spaces, and there is no forced `nowrap`.
- The fixture width is pinned in D6, task 1.8 and the spec scenario: 12 columns, each an unbroken token of about 20
  characters.
  - Rough check at 1280 px: `App.shell.css:9` gives the content column `minmax(0, 1fr)` after the rail and the 248 px
    context list. After page and panel padding, the bubble is at most about 700 px wide at 80%.
  - The table's min-content is about 12 x (140 px + padding), roughly 1,800 px or more. So the scroller overflows at
    both widths.
- The mutation "`overflow-wrap: anywhere` reaching `td`" is in 3.1, against e2e 1.8.

**Round-3 non-blocking notes: all taken up.**
- Note 1: task 1.3 now uses its own `jest.mock` of `config/env` with a non-empty API base and feeds the output of
  `resolveMarkdownUrl("helio://uploads/image/<id>")` into the component.
- Note 2: task 1.9 holds the lazy chunk with `page.route` and asserts that the fallback shows two rows. 3.1 adds the
  mutation "`.message-turn__plain` loses `pre-wrap`" against it.
- Note 4: in 1.7, "unsafe links inactive" and "no img" are labelled GUARD.

**Earlier rounds' CRs still hold.**
- The white-space DOM model is in D2/D7.
- The tokens exist (checked in round 3, and D8 is unchanged).
- The D4 branch is decided on the transformed href.
- The request listener is in D6.
- The test layers fit the global mock (D10, C5).

**New checks this round**
- **D5 raw-HTML probe, resolved in advance.**
  - `frontend/node_modules/react-markdown/lib/index.js:360-365`: with `skipHtml` false, a `raw` node is replaced by a
    `text` node holding the source. With `skipHtml` true it is spliced out.
  - So by default the tag shows as literal text and is never rendered as HTML. That satisfies D5's preference
    ("keeps the visible text").
  - The probe is a real decision with a stated rule, not hand-waving.
- **Bubble and ancestor containment.**
  - `.message-turn` is a column flex container with the default `align-items: stretch` (`MessageTurn.css:6-14`). So
    `.message-turn__text` takes the bubble's width and the scroller gets a definite width.
  - The ancestors are column flex containers: `.active-conversation-panel`, `__transcript` and `.page-shell`. Under
    them sits a `minmax(0, 1fr)` grid track (`App.shell.css:9`, `App.layout.css:3`). A wide table's min-content
    therefore cannot push the page wider.
  - The 390 px e2e measures the page's horizontal overflow anyway.
- **Pure-plugin pattern.** `panels/insight/remarkCitationChips.ts` is ESM-import-free and unit-tested unmocked, which
  is the precedent D7/D10 cite for `remarkSoftBreaks`.
- **Scope and ACs.** Each AC maps to tasks:
  - AC1 (render the elements): 1.7;
  - AC2 (links follow the panel rule): D4, 1.3 and 1.7;
  - AC3 (user messages stay plain): 1.4;
  - AC4 (overflow scrolls inside the bubble): 1.8;
  - AC5 (theme styling): D8 and 3.3.
  The driver additions are also covered: HEL-2039 resting position (1.9), HEL-2038 recovered reply (1.6), and the
  400-line rule (3.4). Nothing goes beyond the ticket, and there is no API or schema change, so no contract delta is
  needed.
- **Internal consistency.**
  - The spec says http/https links open in a new context. That matches D4: absolute http(s) gets the target, and
    root-relative and `mailto:` do not.
  - The proposal, design and tasks agree on the file set (`AssistantMarkdown.tsx`, `AssistantMarkdownView.tsx`,
    `assistantMarkdownComponents.tsx`, `remarkSoftBreaks.ts`).
  - There are no TODO or TBD markers.

### Verdict: CONFIRM

### Non-blocking notes
1. `remarkSoftBreaks` should stay free of ESM-only imports such as `unist-util-visit`, like `remarkCitationChips.ts`.
   Otherwise the pure jest test in 1.2 will fail to load under the jest transform. D7 says "no new dependency" but does
   not say this explicitly.
2. D5 can be closed now: react-markdown 10's default (`skipHtml` false) turns a raw node into literal text
   (`lib/index.js:363`). The e2e should assert that the tag's source text is visible and that no element was created.
3. The spec scenario's `<img src=x ...>` is a relative URL against the app origin, while D6 puts the e2e's raw-img URL
   on a unique test host. Use the unique-host form in the fixture so that the request listener is meaningful. The spec
   wording is illustrative, so this does not need a spec change.
4. Keep the `vite build` chunk listing in the evidence. It is the only check for a transitive static import, because
   the source-scan guard covers two files.
