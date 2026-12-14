## Standing Constraints

- [C1] Never read, print, source or copy any .env file (scripts/concertino/.concertino.env included); no env-dumping
  commands. Servers only via start-servers.sh with the lane DATABASE_URL exported in the same command.
- [C2] Red first with mutations: commit the red run as .txt before implementation code; run full spec files.
- [C3] Lane DB helio_hel2040 for every server, Playwright, e2e cleanup and DB-touching jest/hook run; jest 3 workers,
  Playwright 2 workers total, nice -n 19; Bash timeout 600000; exact-PID stops only (no pkill/pgrep/killall).
- [C4] Scratch in the main checkout's .concertino/scratch/HEL-2040/ only; quoted heredocs only; one Write/Edit per
  file edit; no python/perl/sed in-place edits; no pipes or redirects on test runs.
- [C5] Do not modify the global jest mocks src/test/reactMarkdownMock.tsx or remarkGfmMock.ts; real react-markdown
  output is asserted in e2e (design D10).

## 1. Tests (red first)

### Tests

- [x] 1.1 Run `cd frontend && nice -n 19 npm ci` in the worktree; verify it exits 0.
- [x] 1.2 Jest `remarkSoftBreaks.test.ts` (pure mdast): `a\nb` and `a\r\nb` become text/break/text; inlineCode and code
  untouched; red on main (module missing).
- [x] 1.3 Jest `assistantMarkdownComponents.test.tsx` (direct render): empty href renders a span; https href gets target
  _blank and rel noopener noreferrer; root-relative href no target; `resolveMarkdownUrl("helio://uploads/image/<id>")`
  output under a per-test `jest.mock` of config/env with a non-empty API base opens in a new tab; img renders alt text and no img; table wrapped in `.message-turn__table-scroll`; red on main.
- [x] 1.4 Jest `MessageTurn.markdown.test.tsx`: user turn `**not bold** # not a heading` stays a plain `<p>` (GUARD);
  assistant turn with the lazy view unresolved shows `.message-turn__plain` with the raw text, not inside
  `.message-turn__markdown`, inside `.message-turn__text` (red on main).
- [x] 1.5 Jest static-import guard (matches only static `import/export ... from`): MessageTurn.tsx and
  AssistantMarkdown.tsx import none of react-markdown, remark-gfm, markdownUrls, AssistantMarkdownView (GUARD).
- [x] 1.6 Jest HEL-2038: a reply recovered by converse polling takes the assistant branch (not the user `<p>`); red on main.
- [x] 1.7 e2e `hel2040-assistant-markdown.spec.ts` (stubbed conversation read, no model call, per-test users): element
  set (h2, ul/ol, strong, em, code, pre, a, table, no raw `#`/`**`/`|`); https link target/rel; raw-HTML handling per
  the D5 probe; red on main. Every case in this spec is red-first (red on main); none is a guard.
- [x] 1.8 Same e2e at 390 and 1280 px, table of 12 columns each an unbroken ~20-char token: code block and table
  scroll inside the bubble, bubble within transcript, no page
  horizontal overflow (red on main); no request to the image or raw-img URLs (red-first with the rest of the spec).
- [x] 1.9 Same e2e: two soft-broken lines on two rows; block gaps below 0.5 x line-height + largest block margin for
  heading-paragraph, loose list, tight nested list; a markdown conversation opens at its latest message with the
  composer in view; with the lazy chunk held (`page.route`), the fallback shows a
  two-line reply on two rows (all red-first on main; none is a guard).
- [x] 1.10 Commit the red runs as `.txt` evidence before any implementation code; verify the commit exists.

## 2. Frontend

### Frontend

- [x] 2.1 Add `assistant/ui/remarkSoftBreaks.ts`; verify 1.2 passes.
- [x] 2.2 Add `assistant/ui/assistantMarkdownComponents.tsx` (a/img/table overrides, D4/D6); verify 1.3 passes.
- [x] 2.3 Add `AssistantMarkdownView.tsx` (ReactMarkdown + remarkGfm + remarkSoftBreaks + resolveMarkdownUrl + the
  overrides, raw HTML per D5) and the lazy `AssistantMarkdown.tsx` with the `.message-turn__plain` fallback; verify 1.5
  passes and save a `vite build` chunk listing before/after showing react-markdown absent from the entry chunk.
- [x] 2.4 Branch `MessageTurn` on role per D2 DOM; verify 1.4 and 1.6 pass. `e2e/hel665-message-composer.spec.ts`
  is quarantined in `playwright.config.ts` `testIgnore` (HEL-951/HEL-960) and needs a real model call, so it was not run;
  its two selectors (`.message-turn--user .message-turn__text`, `.message-turn--assistant`) were checked by reading
  `MessageTurn.tsx` and still match.
- [x] 2.5 Styles per D2/D6-D8 (pre-wrap moved to the user `<p>` and `.message-turn__plain`, root `white-space: normal`,
  overflow containment, existing tokens only); verify 1.7-1.9 pass at 390 and 1280 px.
- [x] 2.6 Verify RefinementDialog assistant turns render markdown without overflow (screenshot evidence):
  `e2e/hel2040-refinement-dialog-markdown.spec.ts` (only `POST /api/refinements` stubbed) at 1280 and 390 px; it was red
  first (the `.ask-panel` grid item widened the dialog), fixed by `min-width: 0` on `.refinement-dialog__thread`.
  Screenshots: `e2e-evidence/HEL-2040/refinement-dialog-{desktop,phone}.png`.

## 3. Verification

- [x] 3.1 Record each mutation turning its layer's test red: no target/rel (jest 1.3), img rendered (jest 1.3 + e2e
  request listener), no table scroller (jest 1.3 + e2e 1.8), root `pre-wrap` and `pre-line` on li (e2e 1.9), soft-break
  plugin removed (e2e 1.9), `overflow-wrap: anywhere` reaching `td` (e2e 1.8), `.message-turn__plain` losing
  pre-wrap (e2e 1.9 fallback case), fallback inside `.message-turn__markdown` (jest 1.4), static import of the view (jest 1.5).
- [x] 3.2 Run the HEL-2039 and HEL-2038 e2e specs and the assistant jest suite; verify all pass.
- [x] 3.3 Compare the chat against the running app in light and dark at 390 and 1280 px; save screenshots as evidence.
- [x] 3.4 lint, typecheck, format:check pass; no touched file over ~400 lines.
