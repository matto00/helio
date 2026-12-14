## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 66ae4a2a2b2f28835cbbeec582c7564bd18a7b49. The planning artifacts are untracked in the worktree.

### What I verified (with evidence)

**Round-1 change requests**

- **CR1 (white-space model): mostly resolved, one new contradiction (see CR2 below).**
  - D7 now resets `.message-turn__markdown` to `white-space: normal`.
  - The false "outside p/li" claim is gone, and `pre-line` on `li` is dropped.
  - A soft-break plugin replaces it.
  - Tasks 1.8 and 3.1 add the two-rows check and the block-gap check, with the `pre-wrap` and `pre-line` mutations.
- **CR2 (`--text-md`): resolved.** D8 uses `--text-lg`, `--text-base` and `--text-sm`. I checked that all three exist
  in `theme/theme.root.css:29-31`. `--app-text`, `--app-border-subtle` (theme.colors.css), `--app-accent-text`
  (theme.base.css:140) and `--space-*` (theme.root.css:47ff) also exist.
- **CR3 (static-import mutation): resolved in principle.** Task 1.5 is a source-scan guard, labelled as a guard, and the
  mutation in 3.1 is the static import. See note 3 on what the scan must match.
- **CR4 (D4 branch rule): resolved.** The branch is decided on the transformed href. A resolved upload URL with an API
  base goes to the new-tab branch, and task 1.3 pins it. However, task 1.3 cannot run as planned (CR1 below).
- **CR5 (request measurement): resolved.**
  - D6 and task 1.8 add a request listener for two URLs on a unique test host.
  - Playwright's `request` event fires before DNS resolution, so an `img` that the "img rendered" mutation brings back
    would be recorded. The check is measurable.
  - The check is green on main and is labelled a guard.

**New problems**

- **Jest cannot render real markdown in this repo (new, blocking).**
  - `frontend/jest.config.cjs:13-14` maps `react-markdown` to `src/test/reactMarkdownMock.tsx` and `remark-gfm` to
    `src/test/remarkGfmMock.ts` for every test. react-markdown is ESM-only (`node_modules/react-markdown/package.json`:
    `"type": "module"`), which is why it is mapped.
  - The mock renders `<div data-testid="markdown-content">{children}</div>` and only applies `urlTransform` to the raw
    string. It ignores `components`, `remarkPlugins` and `skipHtml`.
  - No test in `frontend/src` calls `requireActual`/`unmock` on react-markdown.
  - Repo precedent says so explicitly. `InsightPanelBody.test.tsx:26` reads "react-markdown is mocked in jest; the real
    renderer is asserted in e2e". `remarkCitationChips.test.ts:1` tests its remark plugin as a pure mdast transform for
    the same reason.
  - Consequences for the plan:
    - Tasks 1.2 (h2/ul/strong/pre/a/table elements), 1.3 (target/rel, no `img`, raw-HTML handling, upload-link branch),
      1.4 (`<br>` in a `p`) and 1.6 (recovered reply renders markdown elements) can never go green against the real
      implementation.
    - Task 2.1's "verify 1.2-1.4 pass" is unachievable.
    - D5's "probe ... in a test" cannot run in jest.
    - The tempting fix would be editing the shared mock until the tests pass (a fixture change made to pass tests), and
      that mock also serves the panel, insight and ask tests.
  - The plan never mentions the mock.
- **Soft-break plugin vs. GFM tables, autolinks and inline code: sound.**
  - The plugin only touches mdast `text` nodes.
  - GFM table cells hold no newline, since a row is one line.
  - Autolink literals are parsed by micromark before any transform, and their text holds no newline.
  - `inlineCode` and `code` are not `text` nodes, so they are untouched.
  - remark-gfm registers no transformer, so plugin order does not matter.
  - A `break` becomes `br` plus `"\n"` in hast, and the `"\n"` collapses under `white-space: normal`.
  - Setext headings would get a `br`, which is harmless.
  - See note 1 on `\r\n`.
- **Block-gap e2e: measurable, but no threshold is stated.**
  - With `pre-wrap` on the root, each inter-block `"\n"` becomes an anonymous line box of about one line-height
    (14 px × 1.5 = 21 px), which no margin collapse removes.
  - The plan gives no threshold. A competent executor could choose "gap = 0" and fail against D8's block margins. See
    note 2.
  - 3.1 requires the mutation to go red, so a bad threshold would surface there.
- **Fallback vs. rendered-root white-space: contradiction (D1/D2 vs. D7).**
  - D2 puts `message-turn__markdown` on the wrapper `div` that `MessageTurn` renders around `AssistantMarkdown`. That
    wrapper sits outside the Suspense boundary.
  - D7 makes `.message-turn__markdown` `white-space: normal` and says the plain-text fallback "keeps pre-wrap".
  - D1 says the fallback uses "the same element and class the rendered view uses".
  - As written, the fallback is a descendant of `.message-turn__markdown`. It inherits `normal`, so a multi-line reply
    collapses onto one line while the chunk loads. That is a regression from today's rendering.
  - The resting height then differs, unless the fallback has its own rule.
  - Two implementers would build this two different ways.
- **ACs still map to tasks.** No scope drift. `MessageTurn.tsx` is 78 lines.

### Verdict: REFUTE

### Change Requests

1. **Re-plan the test layer around the global jest mock of react-markdown and remark-gfm** (`frontend/jest.config.cjs:13-14`).
   - In design.md, under Decisions or Risks, name the mock and the repo convention: the real renderer is asserted in
     e2e (`InsightPanelBody.test.tsx:26`).
   - Move to Playwright every assertion that needs real react-markdown output:
     - the element set (1.2, assistant part);
     - `target`/`rel` on an https link, no active `javascript:`/`vbscript:`/`data:` link, no `img` for a markdown
       image or raw `<img>`, and raw-HTML handling with its D5 probe (1.3);
     - the recovered reply rendering markdown (1.6), or reduce that jest case to asserting that the recovered turn
       takes the assistant branch (for example, that the `.message-turn__markdown` wrapper or a mocked
       `AssistantMarkdown` receives the text).
   - Keep in jest only what runs without real react-markdown:
     - `remarkSoftBreaks` as a pure mdast transform, following `remarkCitationChips.test.ts` (1.4 becomes: text
       `"a\nb"` turns into `text`, `break`, `text`; `inlineCode`/`code` are untouched);
     - the `a`/`img`/`table` override components rendered directly with props, including the upload-link branch
       with a configured API base, which needs `config/env`'s jest mock (`envMock.ts`);
     - the user-turn guard;
     - the static-import guard.
   - Update task 2.1's "verify" line and 3.1's mutation targets to the layer that actually exercises each mutation.
   - Do not modify `src/test/reactMarkdownMock.tsx` or `remarkGfmMock.ts`.
2. **Specify the DOM structure for the fallback and the rendered root so the white-space rules cannot collide**
   (D1, D2, D7).
   - State which element carries `message-turn__markdown` (`white-space: normal`) and which carries the fallback's
     `pre-wrap`.
   - Example: `MessageTurn` renders `div.message-turn__text`. The Suspense fallback is
     `div.message-turn__plain` (pre-wrap), and the lazy view's root is `div.message-turn__markdown` (normal).
   - Whatever the choice, the fallback must not be a descendant of a `white-space: normal` element.
   - Add an assertion that the fallback keeps line breaks, for example a jest case that renders the fallback (the
     lazy view unresolved) and checks its computed class or style, or an equivalent check.

### Non-blocking notes

1. `remarkSoftBreaks` should split on `/\r\n|\r|\n/`, not only `"\n"`. Model output may carry CRLF, and with
   `white-space: normal` a stray `\r` is harmless, but the soft break would be lost.
2. In 1.8, give the block-gap threshold relative to the computed `line-height` of the markdown root, for example
   gap < 0.5 × line-height plus the largest declared block margin, rather than an absolute pixel value. A blank line
   adds about one full line-height (21 px).
3. The static-import guard (1.5) must match only static `import ... from` / `export ... from` declarations.
   `AssistantMarkdown.tsx` legitimately contains `import("./AssistantMarkdownView")`, and a plain substring scan would
   flag it.
4. Round-1 notes on the PR body deviation and the guard labels are carried into Planner Notes and the tasks. Thanks.
