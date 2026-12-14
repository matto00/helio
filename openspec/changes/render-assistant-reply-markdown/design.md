## Context

`MessageTurn` (`features/assistant/ui/MessageTurn.tsx`) renders `<p className="message-turn__text">{text}</p>` with
`white-space: pre-wrap`. It is used by `ActiveConversationPanel` (the `/chat` page) and by
`dashboards/ui/RefinementDialog.tsx`. `ChatPage` is imported statically by `app/AppRoutes.tsx`, so anything
`MessageTurn` imports statically lands in the entry chunk. HEL-512 deliberately keeps `react-markdown`/`remark-gfm`
out of it: `panels/ui/renderers/MarkdownRenderer.tsx` and `panels/insight/InsightMarkdown.tsx` both `lazy()`-load
their views. Link handling for markdown panels is `resolveMarkdownUrl` (`panels/ui/markdownUrls.ts`): helio upload
refs resolve to the API origin, every other URL goes through react-markdown's `defaultUrlTransform`, which blanks
unsafe protocols. HEL-2039's `useStickToBottom` follows content growth while pinned (ResizeObserver).

## Goals / Non-Goals

**Goals:** assistant markdown rendered safely, wide content contained, entry chunk unchanged, HEL-2039 behaviour
preserved with real late growth. **Non-Goals:** see proposal.md; no change to `MarkdownPanel` or the insight view.

## Decisions

1. **A lazily loaded assistant view, plain-text fallback.** New `assistant/ui/AssistantMarkdown.tsx` (a `lazy()`
   wrapper) and `AssistantMarkdownView.tsx` (the `ReactMarkdown` call). The `Suspense` fallback is the plain text in a
   sibling-position element with today's font and `pre-wrap` (DOM in D2), so the bubble never flashes a skeleton and
   its height changes once, by the formatting delta. Alternative: a static import, rejected because it moves react-markdown into the entry
   chunk (HEL-512). `markdownUrls.ts` imports react-markdown at module level, so it too is imported only by the lazy
   view. A source-scan jest guard fails when `MessageTurn.tsx` or `AssistantMarkdown.tsx` statically imports
   `react-markdown`, `remark-gfm`, `markdownUrls` or `AssistantMarkdownView` (it matches only static `import ... from` /
   `export ... from` declarations, so the dynamic `import("./AssistantMarkdownView")` and type-only imports pass), and the
   static-import mutation is recorded turning it red; a `vite build` chunk listing before/after is one-off evidence.
2. **Branch on role in `MessageTurn`.** `role === "user"` keeps today's `<p className="message-turn__text">` (the
   `.message-turn--user .message-turn__text` selector in `e2e/hel665-message-composer.spec.ts` stays valid); every
   other role renders `div.message-turn__text` (font, size, colour, line-height; NO white-space rule of its own) holding
   `AssistantMarkdown`. Inside it, exactly one of two siblings exists: the Suspense fallback `div.message-turn__plain`
   (`white-space: pre-wrap`, the raw text) or the lazy view's root `div.message-turn__markdown`
   (`white-space: normal`). Neither is a descendant of the other, so the white-space rules cannot collide. The `pre-wrap`
   currently on `.message-turn__text` moves to a `.message-turn--user .message-turn__text, .message-turn__plain`
   selector so the user `<p>` is unchanged. The outcome notes
   and model label are untouched. `RefinementDialog` inherits the change through `MessageTurn`; accepted, because its
   assistant turns come from the same model and have the same stray-syntax problem.
3. **Reuse the panel URL rule, do not extract a shared renderer component.** `urlTransform={resolveMarkdownUrl}` is
   the shared safety rule. The component configs differ in ways a shared component would have to parameterise away:
   panels render images and inherit `--panel-text-override`; the insight view allows no links at all and renders
   citation chips; the assistant view adds link targets and image suppression. A shared component with three option
   sets is more coupling than three small call sites around one URL rule. Planner judgement; the skeptic may challenge.
4. **Link components.** `a`: when the transformed `href` is empty (an unsafe scheme), render the children as a plain
   `span` (no dead `href=""` that reloads the page). The branch is decided on the TRANSFORMED `href` (what the browser
   would follow). When it is absolute `http:`/`https:`, add `target="_blank"` and `rel="noopener noreferrer"`; this
   includes a `helio://uploads/image/<id>` link that `resolveMarkdownUrl` resolved to an absolute API-origin URL (prod,
   cross-origin: it opens in a new tab like any external link). Anything else (root-relative, including an upload URL
   resolved with no API base configured, and `mailto:`) keeps the transformed `href` with the same `rel`, no target. The
   overrides live as exported components in their own module (`assistantMarkdownComponents.tsx`) so jest renders them
   directly with props (D10); a jest case with a configured API base (`config/env` mock) pins the upload-link branch.
   `img`: render the alt text as a `span`, never an `img`: a reply is model output that
   can be steered by fetched web content, and an image URL is fetched without a click (a data-exfiltration channel).
5. **Raw HTML.** Never rendered as HTML (no `rehype-raw`). The executor probes react-markdown 10's default for a raw
   HTML node and picks between the default and `skipHtml`, preferring whichever keeps the visible text of a reply that
   mentions a tag without backticks; the probe and the resulting assertion live in the
   e2e (the real renderer does not run in jest, D10).
6. **Overflow containment.** The bubble gets `min-width: 0` and `max-width: 80%` stays; the prose blocks only
   (`p`, `li`, `h1`-`h6`, `blockquote`) get `overflow-wrap: anywhere` for long words/URLs, and `th, td` reset to
   `overflow-wrap: normal` (cells wrap at spaces as usual, no forced `nowrap`; an unbroken token keeps its width, so a
   wide table scrolls instead of being crushed letter by letter; `li` holding a table is covered because the reset is
   on the cells); `pre { overflow-x: auto; max-width: 100% }`; `table` wrapped, via a
   `table` component override, in a `div.message-turn__table-scroll` with `overflow-x: auto; max-width: 100%`. The
   e2e fixture's table has 12 columns each holding an unbroken ~20-character token (min-content wider than an 80%
   bubble at 1280 px) and measures at 390 and 1280 px: each scroller `scrollWidth > clientWidth`, the bubble's right edge within the
   transcript, `document.documentElement.scrollWidth <= innerWidth`. The same e2e records every request the page makes
   and asserts none goes to the reply's markdown-image URL or its raw `<img src>` URL (both on a unique test host).
7. **Line breaks and the white-space model.** `.message-turn__text` has `white-space: pre-wrap`, and mdast-util-to-hast
   inserts `"\n"` text nodes between blocks (at the root and inside `li`), so any preserved-whitespace rule on the
   rendered tree shows blank lines between blocks. Therefore (DOM in D2): the plain-text fallback
   `.message-turn__plain` keeps `pre-wrap` (today's rendering), and the rendered root `.message-turn__markdown` is
   `white-space: normal` (`pre` keeps its UA `pre`). To keep a reply that uses single newlines readable (today they show
   as line breaks), a small in-house remark plugin (`remarkSoftBreaks`, no new dependency) splits each `text` node on
   `/\r\n|\r|\n/` into `text`/`break` nodes, so a soft
   break inside a paragraph or a tight list item renders as `<br>`; inline code and code blocks are not touched (they are
   not `text` nodes). Jest tests the plugin as a pure mdast transform (`"a\nb"` and `"a\r\nb"` become `text`, `break`,
   `text`; `inlineCode`/`code` untouched); the e2e asserts two soft-broken lines render on two rows and that
   consecutive blocks have no blank-line gap (heading then paragraph, a loose list, a tight list with a nested list,
   measured by bounding-rect gaps: each gap < 0.5 x the root's computed line-height + the largest declared block
   margin; a blank line adds about one full line-height), red under a `pre-wrap`/`pre-line` mutation of the root.
8. **Styling (DESIGN.md tokens).** Scoped under `.message-turn__markdown`: `--text-sm`, line-height 1.5 like today;
   headings `--weight-semibold`, sizes stepped down (h1 `--text-lg`, h2 `--text-base`, h3-h6 `--text-sm`, per the scale in
   `theme/theme.root.css`; no undefined token);
   code uses `--font-mono` with a `color-mix` wash of `--app-text`; tables use `--app-border-subtle` cell borders and
   `--space-*` padding; links `--app-accent-text`. Block margins collapse at first/last child so the bubble padding
   is unchanged. Compared against the running app in light and dark.
9. **HEL-2039 / HEL-2038 interplay.** No change to `useStickToBottom` is planned. The e2e opens a stubbed conversation
   whose replies are markdown (the lazy chunk resolves after first paint: real late growth) and asserts the latest
   message and composer end in view. A jest test drives the HEL-2038 recovery path and asserts the recovered reply
   takes the assistant branch (its text lands inside `.message-turn__text` holding `AssistantMarkdown`, not the user
   `<p>`); real rendering of that branch is proven in e2e. If either fails, the fix is in this change
   (behaviour-preserving to HEL-2039's specs).
10. **Test layers (jest mock).** `frontend/jest.config.cjs` maps `react-markdown` and `remark-gfm` to
   `src/test/reactMarkdownMock.tsx` / `remarkGfmMock.ts` for every test (ESM-only package); the mock prints the raw
   text and ignores `components`, `remarkPlugins` and `skipHtml`. Repo convention (`InsightPanelBody.test.tsx`): the real
   renderer is asserted in e2e. Those mocks are NOT modified (standing constraint C5). Jest holds only what runs
   without real react-markdown: `remarkSoftBreaks` as a pure transform (like `remarkCitationChips.test.ts`), the
   `a`/`img`/`table` override components rendered directly, the user-turn guard, the role branch and fallback DOM
   (the lazy view left unresolved: `.message-turn__plain` present with the raw text, not inside `.message-turn__markdown`),
   the HEL-2038 branch check and the static-import guard. Playwright holds everything that needs the real renderer: the
   element set, `target`/`rel`, unsafe links, image and raw-HTML handling (with the D5 probe), the request listener,
   overflow, soft-break rows and block gaps, and the resting position. Each mutation in tasks 3.1 is run at the layer
   that exercises it.

## Risks / Trade-offs

- [The fallback-to-markdown swap shifts layout once] → same element and font; the e2e asserts the resting position.
- [Soft breaks as `<br>` diverge from CommonMark soft-break rendering] → intended for chat readability (it matches
  today's pre-wrap behaviour); scoped to the assistant
  view only, markdown panels unchanged.
- [Tables of model output can be very wide] → contained by the scroller; no truncation.
- [`MessageTurn.tsx` grows] → far below 400 lines; `assistantConversationsSlice.ts` (392) is not expected to change.

## Planner Notes

- Self-approved: decisions 3 (no shared component), 4 (images as alt text; new-tab external links), 7 (soft breaks),
  and applying the change to `RefinementDialog` (decision 2). None adds a dependency, API change or breaking change.
- Red first (driver constraint C12): the tests group is ordered first in tasks.md, and the red run is committed as
  `.txt` evidence before implementation code, overriding the template's "tests last" ordering.
- The PR body states the deviation from "same rules as markdown panels" explicitly: the URL rule is shared, while
  new-tab external links and alt-text-only images are stricter additions (design-gate round 1 note).
