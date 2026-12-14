## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 66ae4a2a2b2f28835cbbeec582c7564bd18a7b49. The planning artifacts are untracked in the worktree.
I read the live files listed below myself and did not rely on the earlier reports' descriptions.

### What I verified (with evidence)

**Round-2 change requests**

- **CR1 (test layers vs. the global jest mock): resolved.**
  - D10 names the mock: `frontend/jest.config.cjs:13-14` maps `react-markdown`/`remark-gfm` to
    `src/test/reactMarkdownMock.tsx`/`remarkGfmMock.ts`. I read both. The mock renders
    `<div data-testid="markdown-content">` holding the raw text, rewrites only `[..](url)` targets, and ignores
    `components`, `remarkPlugins` and `skipHtml`.
  - Standing constraint C5 forbids editing the mocks.
  - Jest now holds only things that run without the real renderer:
    - the pure mdast plugin (1.2);
    - the override components rendered directly (1.3);
    - the user guard and the fallback DOM (1.4);
    - the static-import guard (1.5);
    - the HEL-2038 branch check (1.6).
  - Every assertion that needs real output moved to Playwright (1.7-1.9). The D5 probe moved to e2e.
- **CR2 (fallback/root DOM): resolved.**
  - D2 gives the DOM exactly. `MessageTurn` renders `div.message-turn__text`, which has no white-space rule. Inside it,
    exactly one of two sibling elements exists: `div.message-turn__plain` (`pre-wrap`) or the lazy root
    `div.message-turn__markdown` (`normal`).
  - The `pre-wrap` moves to `.message-turn--user .message-turn__text, .message-turn__plain`.
  - I checked the current `MessageTurn.css:98-104`, where `pre-wrap` sits on `.message-turn__text`. After the move, the
    user `<p>` is unchanged, and the hel665 selector `.message-turn--user .message-turn__text`
    (`e2e/hel665-message-composer.spec.ts:73`) still matches.
  - Task 1.4 asserts that the fallback holds the raw text, is not inside `.message-turn__markdown`, and is inside
    `.message-turn__text`. It is red on main, because main renders only a `<p>`.
- **Round-2 notes:**
  - CRLF is handled: D7 splits on `/\r\n|\r|\n/` and 1.2 tests `a\r\nb`.
  - The gap threshold is relative: 0.5 x line-height plus the largest block margin (D7, 1.9).
  - The static-import scan matches only static `import/export ... from` (D1, 1.5).

**Mutations in 3.1: does each one run at a layer that can go red?**

- "no target/rel" (jest 1.3): yes, the `a` component is rendered directly.
- "img rendered" (jest 1.3 + e2e request listener): yes. Playwright's `request` event fires before DNS, so an `img`
  aimed at the unique test host is recorded.
- "no table scroller" (jest 1.3 + e2e 1.8): yes, because 1.8 asserts that each scroller exists and scrolls. But see CR1:
  with the correct implementation, the e2e side cannot go green at 1280 px.
- "root pre-wrap" and "pre-line on li" (e2e 1.9): yes. hast's inter-block `"\n"` text nodes become line boxes under
  preserved white-space.
- "soft-break plugin removed" (e2e 1.9): yes. Under `white-space: normal`, `a\nb` collapses onto one row.
- "fallback inside .message-turn__markdown" (jest 1.4): yes. That is exactly 1.4's ancestor assertion.
- "static import of the view" (jest 1.5): yes, the source scan fails.

**Other checks**

- **Feasibility of the e2e stub:** `e2e/hel2038-converse-cutoff-recovery.spec.ts:40` already stubs the conversation
  read with `page.route(/\/api\/assistant-conversations\/[^/?]+$/ ...)`, so a seeded markdown transcript with no model
  call is an established pattern.
- **Existing jest tests:** 12 test files render `MessageTurn` transitively. A synchronous assertion after `render` sees
  the fallback with the identical raw text, and after the lazy chunk resolves the mock prints the same raw text.
  Text-based queries keep working. Task 3.2 runs the assistant suite.
- **Tokens (D8):** these all exist under `frontend/src/theme`: `--text-lg`, `--text-base`, `--text-sm`,
  `--weight-semibold`, `--font-mono`, `--app-text`, `--app-accent-text` and `--app-border-subtle`.
- **Bubble sizing:** `.message-turn` is a column flex container with `max-width: 80%`, `align-self: flex-start`
  (`MessageTurn.css:84-116`). A fit-content bubble whose content is wider than the available space is capped by
  `max-width`, so `pre { overflow-x: auto; max-width: 100% }` scrolls as D6 intends.
- **Scope:** all five ACs map to tasks, and nothing goes beyond them. `MessageTurn.tsx` is 78 lines, and every new file
  is small.

**New problem the revision did not catch (blocking)**

- **D6's `overflow-wrap: anywhere` on the markdown root defeats the table scroller, and therefore D6's own 1.8
  assertion.**
  - `overflow-wrap` is inherited, so every `th`/`td` gets `anywhere`.
  - Unlike `break-word`, `anywhere` adds its soft-wrap opportunities to min-content sizing (CSS Text 3, `overflow-wrap:
    anywhere`). A table in auto layout cannot be narrower than its cells' min-content widths. Under `anywhere`, each
    cell's min-content width shrinks to about one character plus padding.
  - So the table shrinks to fit the bubble and wraps cell text character by character. The scroller then has
    `scrollWidth == clientWidth`, and task 1.8's "each scroller `scrollWidth > clientWidth`" fails with the correct
    implementation.
  - At 1280 px this is near certain: 12 columns of roughly 24 px min-content fit easily in an 80% bubble. At 390 px it
    is borderline.
  - It also contradicts AC 4 as a user would see it: wide tables would be squeezed into unreadable wrapping, not
    scrolled.
  - `pre` is not affected, because `white-space: pre` creates no wrap opportunities.
  - An executor following D6 literally would hit a red 1.8 in task 2.5 and have to improvise. The easy ways out are a
    fixture or threshold change, and the CSS fix is not in the design.

### Verdict: REFUTE

### Change Requests

1. **Stop `overflow-wrap: anywhere` from reaching table cells, and pin the table fixture's width (design D6, tasks
   1.8/2.5).**
   - In D6, scope the long-word rule so tables still scroll. Either:
     - apply `overflow-wrap: anywhere` only to the prose blocks (`p`, `li`, headings, `blockquote`); or
     - keep it on the root and reset `th, td { overflow-wrap: normal; }`.
   - Also decide whether a cell may wrap at spaces (default) or must not (`white-space: nowrap`), and write the choice
     down.
   - In task 1.8 (and the spec scenario's fixture description), require table cell content whose min-content width
     exceeds the bubble at 1280 px. For example, 12 columns each holding an unbroken token of about 20 characters, so
     the table is wider than an 80% bubble at both widths. "12 columns" alone does not guarantee overflow at 1280 px.
   - Add the mutation "`overflow-wrap: anywhere` reaches `td`" to 3.1. It must turn e2e 1.8 red (the scroller stops
     scrolling). This proves the cell reset is load-bearing.

### Non-blocking notes

1. Task 1.3's upload-link case is only meaningful if the test feeds the output of
   `resolveMarkdownUrl("helio://uploads/image/<id>")` into the `a` component under a `config/env` mock with a non-empty
   `API_BASE_URL`. The global `src/test/envMock.ts` sets `API_BASE_URL = ""`, so the test needs its own `jest.mock`
   override. Passing a pre-resolved https string would make the config mock irrelevant and duplicate the https case.
   `resolveMarkdownUrl` works in jest because the mock exports a faithful `defaultUrlTransform`.
2. No check tests the `.message-turn__plain { white-space: pre-wrap }` rule itself:
   - jest maps CSS to `styleMock`;
   - the e2e sees only the resolved view.
   Dropping `.message-turn__plain` from that selector would go unnoticed. That is acceptable as a transient state, but
   consider an e2e that delays the lazy chunk (`page.route` on the chunk) and asserts that the fallback shows a
   multi-line reply on two rows.
3. The static-import guard scans two files only, so a transitive static path is caught only by the one-off
   `vite build` listing. Example: `MessageTurn` importing a helper that imports `markdownUrls`. This is acceptable as
   designed. Keep the listing in the evidence.
4. In 1.7, "unsafe links inactive" is green on main, because main has no `a` at all. Label that sub-assertion GUARD in
   the red-run `.txt`, as 1.8 and 1.9 already do for theirs.
