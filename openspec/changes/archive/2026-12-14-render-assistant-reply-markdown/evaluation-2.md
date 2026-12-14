## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD: c2acdb7555d6838002c1c02cb4baeef3dfed22e5. The diff base is 66ae4a2a2, resolved live. Cycle-2 delta: `65770c70b..c2acdb755`.

### Phase 1: Spec Review — PASS

Each cycle-1 change request is resolved:
1. **Task 2.6:** done.
   - What was added: `e2e/hel2040-refinement-dialog-markdown.spec.ts` (98 lines). Only `POST /api/refinements` is stubbed, using the same seam pattern as `hel2032-refine-in-ask-dialog.spec.ts`.
   - What it asserts: the element set, no `img`, and that the code block and table scroll inside the bubble. It also asserts that the bubble stays within the dialog, the dialog and page do not overflow, and no image URL is requested.
   - Viewports: 1280 px (desktop) and 390 px (phone).
   - Red first: the executor's evidence says it was red before the `RefinementDialog.css` fix. I did not mutate code to reproduce that (I have no write role). The fix is consistent with it: `.refinement-dialog__thread` is a grid item of `.ask-panel` (`display: grid`, `ask.css:3`), whose automatic min width is the min-content of its children.
2. **Task 2.4:** the text now says, accurately, that hel665 is quarantined (testIgnore, HEL-951/HEL-960), needs a real model, and that its selectors were checked by reading the code.
3. **GUARD labels:** both mislabelled e2e cases were renamed, and the spec header now says every case is red-first.

The request-listener mutation is now isolated. In it, `new Image().src` fires while the `img` count stays 0, and evidence records the listener going red on its own.

All constraints C1-C5 are still honoured, and nothing outside the ticket's scope changed.

### Phase 2: Code Review — PASS

Gates, all run fresh in WORKTREE_PATH and all exit 0:
- `npm run lint`
- `npm run format:check`
- `npm --prefix frontend run typecheck`
- `npm test` with the lane DB: root 134 suites / 1377 tests, frontend 1218 suites / 12327 tests
- `npm --prefix frontend run build`

The new production edit is `RefinementDialog.css:13-15`, which adds `min-width: 0` on `.refinement-dialog__thread`:
- **Usage:** the class is used only at `RefinementDialog.tsx:156`.
- **Layout effect:** the rule only lets the thread shrink below its content's min-content inside the `.ask-panel` grid, so it cannot widen anything. Plain-text turns already wrapped, so the dialog's other states (form, error, review) are unaffected.
- **Comment:** it explains why the rule exists.
- **hel2032 coverage:** I ran the full hel2032 refine spec against this commit: 6/6 passed. That covers the light/dark and desktop/phone flows (retry, result, review, apply, undo) and both reachability cases.

All files are well under 400 lines.

### Phase 3: UI Review — PASS

Servers were started with start-servers.sh with the lane DB in the same command, and stopped with stop-servers.sh. I ran the following with 2 workers, and all 34 tests passed:
- `hel2040-refinement-dialog-markdown`
- `hel2032-refine-in-ask-dialog`
- `hel2040-assistant-markdown`
- `hel2039-chat-opens-at-latest`
- `hel2038-converse-cutoff-recovery`

The run's global teardown deleted all 34 throwaway users.

Screenshots of the refinement dialog from my run (dark theme, desktop and phone) show:
- the heading, bold text and inline code;
- the code block and table scrolling inside the bubble;
- a sheet that is not widened;
- the image shown only as its alt text.

Persisted copies:
- /home/matt/Development/helio/.concertino/runs/HEL-2040/evidence/e2e-evidence/HEL-2040/refinement-dialog-desktop.png
- /home/matt/Development/helio/.concertino/runs/HEL-2040/evidence/e2e-evidence/HEL-2040/refinement-dialog-phone.png

The chat-page light/dark evidence from cycle 1 still applies: the cycle-2 delta has no MessageTurn or AssistantMarkdown CSS change.

### Overall: PASS

### Non-blocking Suggestions
- `tasks.md` 1.8 and 1.9 still say "(GUARD)" for the request listener and the fallback case. That contradicts the spec header ("none is a guard"). Reword them at archive time.
- In WIDE_REPLY, GFM turns the bare image URL into a clickable autolink: it is navigated only on click, and nothing is fetched on render. That is acceptable, but a later fixture could keep the bare URL out to separate the cases.
- Process: the executor reports piping two Playwright runs through grep before the final unpiped run. This breaks the lane rule but has no effect on the code. My own runs above are the evidence.
