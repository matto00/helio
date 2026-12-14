## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 66ae4a2a2b2f28835cbbeec582c7564bd18a7b49. The planning artifacts are untracked in the worktree.

### What I verified (with evidence)

- **Entry-chunk claim: TRUE.** `src/main.tsx:7` statically imports `App`. `app/App.tsx:40` statically imports
  `AppRoutes`. `app/AppRoutes.tsx:4` statically imports `ChatPage`. `ActiveConversationPanel.tsx:14` and
  `dashboards/ui/RefinementDialog.tsx:10` statically import `MessageTurn`. react-markdown is reachable today only
  through lazy boundaries: `MarkdownRenderer.tsx` uses `lazy(() => import("../MarkdownPanel"))` and
  `InsightMarkdown.tsx` uses `lazy(() => import("./InsightMarkdownView"))`. `markdownUrls.ts` imports
  `defaultUrlTransform` from react-markdown at module level, so it must only ever be imported from the lazy view (D3
  already does this). D1's lazy wrapper is therefore needed.
- **No shared renderer (D3): accepted.** `MarkdownPanel.tsx` is a bare `<ReactMarkdown remarkPlugins={[remarkGfm]}
  urlTransform={resolveMarkdownUrl}>` with images enabled and `--panel-text-override`. The insight view is configured
  differently. The one shared piece is the URL rule, and D3 reuses it. Extracting a component would parameterise three
  divergent configs for one line of shared code, so I agree with the planner.
- **New-tab links and alt-text images vs. "same rules as markdown panels".** `MarkdownPanel` sets no target/rel and does
  render images. The plan keeps the panels' URL rule, which is the safety part of the AC, and adds stricter behaviour:
  `noopener noreferrer` on links, and no image fetch. The image decision has a real justification: assistant output can
  be steered by `web_search` content, and an auto-fetched image URL is an exfiltration channel. I accept both as
  deliberate, recorded deviations (Planner Notes). See the non-blocking note.
- **HEL-2039 interplay: sound.** `hooks/useStickToBottom.ts` puts a ResizeObserver on the panel root and calls
  `scrollToEnd` while pinned. `onScroll` only unpins when `top < lastTop && height >= lastHeight`, so a lazy swap that
  grows or shrinks the content keeps a pinned reader pinned. Plan D9 (no hook change; an e2e asserts the resting
  position) is adequate.
- **Raw HTML (D5).** This is a bounded executor probe with a stated tie-break, not hand-waving. react-markdown 10 turns
  `raw` nodes into text unless `skipHtml` is set, so the default already meets the tie-break.
- **White-space model (D2/D7/D8): DEFECT, see CR1.** `MessageTurn.css` gives `.message-turn__text` the rule
  `white-space: pre-wrap`. D2 renders the markdown root as `div.message-turn__text message-turn__markdown`, so
  pre-wrap is inherited by the whole tree. mdast-util-to-hast inserts `"\n"` text nodes between root-level blocks
  (`state.wrap`). In list items it inserts them before and after block children: for a loose list, `li` gets
  `["\n", p, "\n", p, "\n"]`; for a tight item with a nested list, `["text", "\n", ul, "\n"]`. With preserved
  newlines, each of these becomes a visible blank line box. D7 claims "whitespace between block elements is not
  affected because it sits outside p/li", which is false twice:
  - the root-level `"\n"` nodes sit inside the pre-wrap root;
  - the `li` ones sit inside the `pre-line` `li`.
  The tests cannot catch this: jest has no layout, and the "two lines on two rows" e2e check is in D7 but missing from
  task 1.6.
- **Tokens (D8): DEFECT, see CR2.** `--text-md` does not exist. `theme/theme.root.css:27-34` defines
  micro/xs/sm/base/lg/xl/2xl/3xl. The other named tokens exist: `--text-lg`, `--text-sm`, `--weight-semibold`,
  `--font-mono` (theme.root.css), `--app-accent-text` (theme.base.css) and `--app-border-subtle` (theme.colors.css).
- **Mutation plan (3.1): DEFECT, see CR3.** I searched `scripts/`, `frontend/src`, `frontend/scripts`, `e2e/` and
  `.github` for an entry-chunk guard: there is none. The "static import" mutation cannot turn any jest or e2e test red.
  The `vite build` listing in 2.2 is one-off evidence, not a test.
- **Red-on-main.** These go red trivially on main (no markdown elements): 1.2 (assistant part), 1.3 and 1.5. The 1.6
  overflow case is red because no scroller element exists. These pass on main and are guards, which is acceptable but
  must be labelled as guards (C12): the 1.2 user-turn case, 1.4 and the 1.6 latest-message case. The real failure
  probes are the mutations in 3.1, except the static-import one (CR3).
- **D4 contradiction, see CR4.** D4 puts "a resolved upload URL" in the no-target branch. But `resolveMarkdownUrl`
  rewrites `helio://uploads/image/<id>` to `<API origin>/api/uploads/image/<id>`, which in prod is an absolute
  `https:` URL on another origin. That puts it in the `target="_blank"` branch. The two rules disagree on the same
  input.
- **Spec "no request is made for either URL" (images), see CR5.** No task measures requests. Tasks 1.3 and 1.6 only
  assert that no `img` element is rendered.
- File-size risk: `MessageTurn.tsx` is about 90 lines. The new files are small. No scope drift past the ACs. All five
  ACs map to tasks.

### Verdict: REFUTE

### Change Requests

1. **Fix the white-space model (design D2/D7/D8, tasks 1.4/1.6/2.4).**
   - State that `.message-turn__markdown` resets to `white-space: normal`. The plain-text Suspense fallback keeps
     pre-wrap, so the fallback and the rendered root cannot both rely on the single `.message-turn__text` rule
     unchanged.
   - Replace `pre-line` on `li`. It renders hast's inter-block `"\n"` nodes as blank lines in loose and nested lists.
     Either apply `pre-line` to `p` only and handle tight-list text another way, or convert soft line breaks to
     `break` nodes with a small in-house remark visitor (no new dependency).
   - Delete the false "sits outside p/li" claim.
   - Add the promised "two lines render on two rows" assertion to task 1.6.
   - Add an e2e layout assertion that consecutive blocks have no blank line between them, measured by bounding-rect
     gaps. Cover a heading followed by a paragraph, a loose list, and a tight list with a nested list. It must go red
     under a pre-wrap or pre-line-on-li mutation.
2. **Replace `--text-md` in D8** with an existing token (`--text-base` or `--text-sm`; the scale is in
   `theme/theme.root.css`). An undefined `var()` silently falls back to the inherited size and would pass review
   unnoticed.
3. **Give the static-import mutation a check that can go red, or drop it from 3.1.** Two options:
   - add a guard that fails when `MessageTurn.tsx` or `AssistantMarkdown.tsx` statically import `react-markdown`,
     `remark-gfm`, `markdownUrls` or `AssistantMarkdownView`, either as a source-scan jest test or as a scripted
     assertion over the `vite build` manifest, and record that mutation going red;
   - or remove "static import" from the mutation list and label the build listing as one-off evidence, not a test.
4. **Resolve the D4 branch rule.** Say whether the target/rel decision uses the original URL or the transformed one,
   and where a resolved upload URL (absolute and cross-origin in prod) lands. Pin the result with a jest case using a
   configured API base.
5. **Either measure or soften the spec's "no request is made for either URL".** Add a request listener in the 1.6 e2e
   that asserts no request to the image and raw-`img` URLs. Otherwise reword the scenario to what is tested (no `img`
   element rendered).

### Non-blocking notes

- The AC says "following the same rules as markdown panels". The plan follows the panels' URL rule and adds new-tab
  links and alt-text images. Call this deviation out in the PR body so the owner sees it. Do not leave it only in
  Planner Notes.
- In task 1.2, label the user-turn case as a guard (it is green on main) so the red-run `.txt` is not read as all-red
  evidence.
- 1.5 (HEL-2038 recovery) goes through the same `MessageTurn` path as 1.2, so it mostly re-proves 1.2. Keep it, but
  its value is as a regression guard on the recovery wiring.
