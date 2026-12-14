## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: 65770c70b7ff8645748658e3428507540ea4bb96 (diff base 66ae4a2a2, resolved live with resolve-review-base.sh).

### Phase 1: Spec Review — FAIL

The code does what the ticket asks. All five acceptance criteria are met and checked against fresh evidence:
- Markdown element set: e2e "renders the markdown element set".
- Safe links through the panel URL rule (`resolveMarkdownUrl`), with new-tab `rel="noopener noreferrer"`: jest plus e2e.
- User turns stay plain text: jest GUARD.
- Scrolling at 390 and 1280 px: e2e.
- Token styling in both themes: screenshots below.

The phase still fails because the task list does not match what was verified:

1. **Task 2.6 is unchecked.** It asks for proof that the RefinementDialog renders assistant markdown without overflow. proposal.md and design.md D2 bring that surface into scope ("Every surface that renders `MessageTurn`"), but nothing tests it. The thread markup in `frontend/src/features/dashboards/ui/RefinementDialog.tsx:156-160` uses the same column flex as the chat page (`RefinementDialog.css` `.refinement-dialog__thread`). It sits inside BottomSheet, though, which the chat-page overflow e2e does not cover. Whether wide content stays contained there is unproven.
2. **Task 2.4 is checked, but its text is wrong.** It says "verify ... `e2e/hel665-message-composer.spec.ts` pass", and that spec was never run, for two reasons:
   - `playwright.config.ts:95-99` puts it in `testIgnore`: it is quarantined under HEL-951 (follow-up HEL-960). That explains the "No tests found" output.
   - It needs a real `ANTHROPIC_API_KEY` model call, which the lane rules forbid.

   I checked by inspection that its only selectors still match. `.message-turn--user .message-turn__text` is still a `<p>` (`MessageTurn.tsx:71-72`), and `.message-turn--assistant` is unchanged. The task text must say that rather than claim a pass.

Everything else passes:
- No acceptance criterion was silently reinterpreted.
- No scope creep: frontend only, with no dependency, API or schema change.
- The spec delta matches the implementation.
- Constraints C1-C5 are honoured in the diff, and the global jest mocks are untouched.

### Phase 2: Code Review — PASS

Gates, run fresh in WORKTREE_PATH after `nice -n 19 npm ci`, all exit 0:
- `npm run lint`
- `npm run format:check`
- `npm --prefix frontend run typecheck`
- `npm test` (with `DATABASE_URL`/`DB_USER` set to the lane DB): root 134 suites / 1377 tests; frontend 1218 suites / 12327 tests.
- `npm --prefix frontend run build`

The build keeps the renderer out of the entry chunk. `AssistantMarkdownView-*.js` is a separate lazy chunk that imports the shared `lib-*.js` react-markdown chunk. `index-*.js` and `app-*.js` each return 0 matches for `Cannot handle unknown node|remark-gfm|micromark`. HEL-512 holds.

Code checks:
- Every CSS token used exists (`--space-1/2/3/5`, `--app-radius-sm/md`, `--font-mono`, `--app-accent-text`, `--app-text-muted`, `--text-xs/sm/base/lg`, `--weight-semibold`, `--app-border-subtle`, `--app-text`).
- No literal font sizes, numeric font weights or hex colours.
- Every margin and padding uses a `--space-*` token. `border-left: 2px` and the 1px hairlines are borders, which the spacing rule does not cover.
- Line-heights 1.5/1.4 are unitless, as the existing `MessageTurn.css` already does.
- No `any`. The `node: _node` destructure only keeps react-markdown's `node` prop off the DOM.
- No dead code, no TODOs.
- File sizes are all well under 400 lines (largest new file: the 205-line e2e spec). `MessageTurn.tsx` grew by 8 lines, and `assistantConversationsSlice.ts` is untouched.
- Images render as alt text only, and the e2e request listener confirms no fetch. Raw HTML is shown as literal text (no rehype-raw). An unsafe href renders as a `span`, so there is no dead `href=""`.
- `remarkSoftBreaks` only touches `text` nodes, as designed.

### Phase 3: UI Review — PASS (for the chat page; the RefinementDialog is unverified, see Phase 1 item 1)

Servers were started with start-servers.sh on 7472/10379 against the lane DB, and stopped with stop-servers.sh afterwards.

- **e2e:** `hel2040-assistant-markdown`, `hel2039-chat-opens-at-latest` and `hel2038-converse-cutoff-recovery` ran with 2 workers: 26 passed, cleanup removed all throwaway users. That covers:
  - the HEL-2039 resting position with real lazy-chunk late growth;
  - HEL-2038 recovery (e2e spec plus the new jest branch test);
  - overflow containment at 390 and 1280 px, with no page horizontal overflow;
  - soft-break rows, block gaps, and the plain-text fallback while the chunk is held.
- **Console:** I re-ran 6 cases with `--trace on` and read the console entries from the traces. The only error in each trace is the expected pre-login `401 /api/auth/me` from the login page; nothing came from the reply rendering.
- **Styling in both themes:** I inspected screenshots from my own run against the running app. The code wash, table hairlines and accent link follow the theme, the heading scale reads correctly, and nothing breaks at 390 px. Persisted copies:
  - /home/matt/Development/helio/.concertino/runs/HEL-2040/evidence/e2e-evidence/HEL-2040/reply-light-390.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2040/evidence/e2e-evidence/HEL-2040/reply-light-1280.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2040/evidence/e2e-evidence/HEL-2040/reply-dark-390.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2040/evidence/e2e-evidence/HEL-2040/reply-dark-1280.png
- **Accessibility:** links are native `<a>` elements with their text as the accessible name, so they are keyboard-focusable.

### Overall: FAIL

### Change Requests
1. **Complete task 2.6.** Show that RefinementDialog assistant turns render markdown and that a wide code block and table scroll inside the bubble without widening the BottomSheet. Measure at 390 and 1280 px, with no model call: stub `POST /api/refinements` (or whatever the dialog's converse path is) with `page.route`. An e2e case in `e2e/hel2040-assistant-markdown.spec.ts` (or a sibling spec, to keep it under 400 lines) that asserts what `measureWide` asserts, but against the dialog's bubble and the sheet, is best. Then check the box, with the persisted screenshot path.
2. **Correct task 2.4's text in `tasks.md`.** `e2e/hel665-message-composer.spec.ts` is quarantined by `playwright.config.ts` `testIgnore` (HEL-951/HEL-960) and needs a real model, so it was not run. Replace the claim that it passes with what was actually verified: its two selectors still match, per `MessageTurn.tsx:71-72`.
3. **Fix the GUARD labels in `e2e/hel2040-assistant-markdown.spec.ts`.** "GUARD images are never rendered or fetched..." (line ~84) and "GUARD the fallback shows a two-line reply..." (line ~140) are red on main, as `evidence/red-run.txt` itself notes, so they are not guards. Drop the prefix or relabel them as red-first cases, so a label means what it says.

### Non-blocking Suggestions
- The `overflow-wrap: anywhere` on `td` mutation is red only at 1280 px. At 390 px the crushed table is still wider than the bubble, so that case cannot detect it. This is acceptable, since one red width is enough, but the evidence file could say so in the spec comment.
- The e2e request-listener assertion (no fetch of the image URLs) was not shown red on its own: the `img`-rendered mutation went red on the `img` count first. A separate mutation, rendering `<img>` while keeping the count check off, would prove the listener works.
- `evidence/build-chunks-and-mutations.txt` "Final runs" says the jest numbers came from before the CSS-only follow-ups. My fresh full-suite run above supersedes them.
- Process note, not a code issue: the executor reported piping test runs through grep/tail against the lane rule, and putting the jest red run only in the `.txt` (the hook refused the import-of-missing-module commit). The red evidence is still recorded, and C12 allows this fallback.

### Follow-up candidates (not filed)
- None new. hel665/hel666 un-quarantine is already HEL-960.
