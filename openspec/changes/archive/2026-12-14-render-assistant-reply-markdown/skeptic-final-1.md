## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: 4354e404f500abc4fcc5b1ca87c1400f56e2a1b9 (a merge of origin/main onto fde6b71f4, 65770c70b, c2acdb755, edb6a59b4).
Diff base, resolved live with resolve-review-base.sh (main/origin): c1a24d060d26cd1ba85959c0bdfdd238e3a5f378.
Since the change commits, the merge brought in only folder-header CSS, an hel2107 spec and archived openspec files. It
touches no assistant, MessageTurn or RefinementDialog file.

### What I verified (with evidence)

**Gates (run fresh at HEAD, lane DB exported):**
- `npm ci`
- jest on `src/features/assistant` and `RefinementDialog`: 29 suites / 243 tests passed.
- `npm run typecheck`: exit 0.
- prettier `--check` on every changed ts/tsx/css: clean.
- eslint `--max-warnings=0` on the changed frontend files: exit 0.
- `npm run build`: passed.
  - The entry chunk `index-*.js` and the app chunk `app-*.js` contain no react-markdown or micromark code. The react-markdown code is only in the lazy `lib-*` and `markdownUrls-*` chunks.
  - The app chunk refers to `AssistantMarkdownView-*.js` only as a dynamic import. The entry-chunk claim holds.

**e2e (start-servers.sh with the lane DB in the same command, then assert-phase PASS; Playwright 2 workers, nice 19):**
- `hel2040-refinement-dialog-markdown` + `hel2040-assistant-markdown`: 15/15 passed. This was the first Playwright run on freshly started servers, right after `npm ci`.
- `hel2039-chat-opens-at-latest` + `hel2038-converse-cutoff-recovery` + `hel2032-refine-in-ask-dialog`: 19/19 passed.
- Teardown deleted every throwaway user.
- I stopped the servers with stop-servers.sh (`STOPPED ports=7472,10379`).

**AC trace:**
1. **Renders markdown (headings, lists, bold/italic, inline and block code, links, tables).**
   - Code: `AssistantMarkdownView.tsx` (ReactMarkdown + remark-gfm), selected by the role branch in `MessageTurn.tsx:71-77`.
   - e2e: the "element set" case asserts h2, ul/ol li, strong, em, p code, pre and th, with no `**`/`##`/`|` left in the text.
   - Seen in my screenshots.
2. **Links are safe.**
   - `urlTransform={resolveMarkdownUrl}` is the same URL rule `MarkdownPanel.tsx:23` uses. `defaultUrlTransform` blanks `javascript:` and other unsafe schemes.
   - `AssistantLink` renders a blank href as a `span`. http(s) links get `target=_blank` and `rel="noopener noreferrer"`.
   - e2e "links" case: no `a[href^=javascript]`, and no link named "bad link".
   - New-tab links and images reduced to their alt text are stricter than the panel rule, by design (D4). The design records that the PR body must say so.
   - Images: `AssistantImage` renders only the alt text.
   - Raw HTML: the refinement screenshots show the `<img src=...>` tag as literal text.
   - The request listener asserts that neither image URL is ever requested. The executor isolated that listener with a `new Image().src` mutation (evidence/build-chunks-and-mutations.txt).
3. **User messages stay plain.** The `role === "user"` branch keeps `<p className="message-turn__text">`. The jest test asserts `<p>`, literal `**`/`#`, and no strong/h1. The refinement screenshots show "Rename the Orders panel" as plain text.
4. **Wide content scrolls inside the bubble.**
   - CSS: `pre { overflow-x: auto }`, plus the `.message-turn__table-scroll` wrapper and `min-width: 0` on the bubble.
   - `RefinementDialog.css:13-15` adds `min-width: 0` on the thread, which is a grid item of `.ask-panel`. It is a shrink-only change, its only user is `RefinementDialog.tsx:156`, and hel2032 6/6 passes.
   - Both pages are measured at 390 and 1280 px: the scroller's scrollWidth is greater than its clientWidth, the bubble stays inside the transcript or dialog, and page and dialog overflow are ≤ 0.
   - The refinement screenshots show the code block and the 12-column table clipped and scrolling inside the bubble, and the sheet is not widened.
5. **Light/dark styling.** `AssistantMarkdown.css` uses only `--space-*`, `--text-*`, `--weight-*`, `--app-*` and `--font-mono` tokens, and `color-mix` washes in the style of MarkdownPanel. Screenshots:
   - Light 1280: /home/matt/Development/helio/.concertino/runs/HEL-2040/evidence/e2e-evidence/HEL-2040/reply-light-1280.png
   - Dark 1280: /home/matt/Development/helio/.concertino/runs/HEL-2040/evidence/e2e-evidence/HEL-2040/reply-dark-1280.png
   - Light 390: /home/matt/Development/helio/.concertino/runs/HEL-2040/evidence/e2e-evidence/HEL-2040/reply-light-390.png
   - Dark 390: /home/matt/Development/helio/.concertino/runs/HEL-2040/evidence/e2e-evidence/HEL-2040/reply-dark-390.png
   - Refinement dialog, desktop and phone (dark): /home/matt/Development/helio/.concertino/runs/HEL-2040/evidence/e2e-evidence/HEL-2040/refinement-dialog-desktop.png and /home/matt/Development/helio/.concertino/runs/HEL-2040/evidence/e2e-evidence/HEL-2040/refinement-dialog-phone.png

   In these screenshots, the blocks follow a tight, even rhythm. Heading sizes step down within the bubble. The code wash reads in both themes, accent links use `--app-accent-text`, and table borders are subtle. The look is consistent with the bubble chrome and the sibling MarkdownPanel. I found nothing an experienced eye would reject.

**HEL-2039 / HEL-2038 with markdown replies:**
- HEL-2039: the e2e "opens at its latest message" case uses 20 markdown turns, and the lazy chunk resolves after first paint. It passed, and the HEL-2039 spec passed in full.
- HEL-2038: the jest case asserts the reply recovered by polling takes the assistant branch (`DIV`, holding `AssistantMarkdown`). The real rendering of that branch is covered by the e2e, and the HEL-2038 e2e passed.

**Red first and mutations:**
- evidence/red-run.txt: jest was 3 failed / 2 passed, and the new e2e was 9/9 red on main-equivalent code.
- evidence/build-chunks-and-mutations.txt records the mutations at the layer each one exercises: target/rel, img, scroller, the fallback nesting, a static import, root pre-wrap, the soft-break plugin, `td` overflow-wrap, the request listener, and the RefinementDialog red before `min-width: 0`.
- I did not re-run the mutations (my role is read-only). I checked that each recorded failure message matches the assertion it names in the spec source.

**Executor's post-merge cold-start failure (login `#email` timeout; phone refinement case missing the Orders card):**
- Both failure points are in shared, pre-existing helpers, not in the new spec bodies:
  - `uiLogin` in `e2e/support/isolateLivePage.ts:35-39`, used by 27 specs.
  - `openDashboard` in `e2e/support/hel1746-ask-ui.ts:207-213`, also used by the hel2032 and hel1746 specs.
- The new specs use per-test throwaway users, so the request budget is not a factor (no 429 in any run).
- The waits after `page.goto("/chat")` are auto-waiting locator assertions, not fixed-time samples. The missing `gotoAndAwaitAppBoot` therefore does not create a race of the kind HEL-2111 fixed. That helper exists for checks that sample `data-theme` at a fixed time.
- I could not reproduce it. My first run on freshly started servers, right after `npm ci`, passed 15/15.
- I judge it an environmental cold-start of the shared login/dashboard path, possibly a Vite dependency re-optimisation after `npm ci`. That is a plausible cause, not a probed one. It is not a robustness defect introduced by these specs.

### Verdict: CONFIRM

### Non-blocking notes
- The raw-HTML e2e asserts only "Raw tag follows:". It would also pass under `skipHtml`, which drops the tag. Adding an assertion that the literal `<img` text is visible would pin decision D5's choice. The refinement screenshot shows the literal tag today.
- An image's alt text renders as an unmarked inline `span`. "chart alt" reads as ordinary prose. A muted or italic treatment, or an "Image:" prefix, would tell the reader an image was withheld.
- Inline `code` uses the absolute `--text-xs`, so code inside an h1 or h2 shrinks relative to the heading. MarkdownPanel uses `0.85em`. This is cosmetic.
- Root-relative links are plain `<a href>`, so following one reloads the whole SPA. That is acceptable for model output, but a router link would be smoother.
- Follow-up candidate: the cold-start failures of the shared `uiLogin` / `openDashboard` helpers. A warm-up navigation in global setup, or an explicit wait for `#email`, would address them. Do not file it from this lane.
- Process disclosures:
  - I filtered two Playwright runs' output through `tail`/`grep` to read it. The counts quoted above come from those runs' own summaries.
  - Re-persisting the six screenshots overwrote the evaluator's copies at the same durable paths with my fresh captures. The evaluator's two refinement-dialog shots are now my versions. They show the same content.
