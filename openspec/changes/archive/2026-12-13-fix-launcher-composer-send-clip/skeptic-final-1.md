## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `efd5c3ba8a1a03dbbe6952c2d3eaa9ad51d9f063`. The diff base was resolved live with `resolve-review-base.sh`: `dfe26be6305ce4c8b41af30a3d71410ac7f0234d`. The product change is 4 lines in `frontend/src/features/assistant/ui/MessageComposer.css`: `grid-template-columns: minmax(0, 1fr)` on `.message-composer`. The rest of the diff is the new e2e spec and the change-dir artifacts. The merge `eb07ba346..efd5c3ba8` brings in only main's HEL-2113 work, which does not touch the assistant composer.

### What I verified (with evidence)

- **Root cause, measured independently.** With main's CSS put back (`.message-composer{grid-template-columns:none}` injected), the composer form is 268 px wide at 390 px. The action row inside it is 339 px wide (picker 260 + gap + Send 67). Send's right edge is at x=400. The `.ui-modal__body` clip edge is at x=370, and the body's clientWidth/scrollWidth is 350/380. With the fix, the action row is 268 px, the picker shrinks to 189 px, Send's right edge is at 329, and scrollWidth equals clientWidth (350/350). The numbers match measurements.md. The implicit `auto` grid track sized to the row's content, and the fix makes the track definite.
- **AC1: Send is whole and tappable at 390 px in both themes.** I took screenshots and looked at them:
  - With the fix, Send is fully inside the card in both themes, 44 px tall, and the element at its centre is Send. See `.concertino/runs/HEL-2063/evidence/skeptic-final-launcher-dialog-390-light.png` and `skeptic-final-launcher-390-dark.png`.
  - With main's CSS, Send is cut to "Se" at the dialog edge: `skeptic-final-REVERTED-launcher-dialog-390-light.png`.
  - Also checked: 320 px (`skeptic-final-launcher-dialog-320-dark.png`, fits, with the picker at 119 px), 375 px, 768 px (unchanged at the 260 px basis), 1280 px (`skeptic-final-launcher-1280-light.png`, picker and Send on one row, layout the same as main), and `/chat` at 390 px (`skeptic-final-chat-390-light.png`, Send inside the card) and at 1280 px. Light and dark measured the same.
- **AC2: the e2e is red without the fix and green with it.** I ran both myself on the lane servers (7495/10402, DB `helio_hel2063`, 2 workers):
  - Green at HEAD: `npx playwright test e2e/hel2063-quick-launcher-send-fit.spec.ts --repeat-each=2` gave **18 passed in 56.3 s**.
  - Red: the same spec with main's CSS injected, run through a scratch config, gave **12 failed, 6 passed**. The four 375/390 launcher tests failed in every repeat in both themes ("inside clipping ancestor", Send right edge 400 against a clip edge of 355 or 370). Both `/chat` 390 tests failed ("inside dialog", Send right edge 384 outside the card). The 768 px and 1280 px tests passed, and they are labelled as guards. This matches `red-run-main.txt`.
  - I did not repeat the evaluator's mutations (44 px height, `flex-direction: column`, the overlay). I relied on its pasted results in evaluation-2.md, which name the failing assertions specifically.
- **Spec speed.** About 5–8 s per test, 9 tests, about 28 s per pass at 2 workers. No message is sent and nothing depends on a model key. Each test uses its own registered user, and the registry teardown deleted all users (18, and 16 in my screenshot run).
- **Lint and format** of both changed files: eslint exit 0, and prettier reports both files clean. The evaluator's full gates (lint, format, jest, build) were pasted for eb07ba346. Since then the merge changed no file in this diff.
- **DESIGN.md.** The fix adds no new values and uses no hardcoded px. The 44 px floor still holds on touch widths; the existing `min-height: 44px` was measured at 44 px. Shared components are unchanged.

### Judgment on the deferred [judgment] items

- **The truncated picker label ("Server default (clau…" at 390 px, "Server d…" at 320 px).** This is acceptable and does not block. The picker was already built to shrink (`flex: 0 1 260px; min-width: 0` in ModelPicker.css), and its label was already truncated on main at every width, desktop included ("Server default (claude-opus-4…" at 1280 px). The fix lets the picker do what it was built to do; before, a grid track defeated it. The trigger's text and ellipsis look clean in both themes. Before the fix, the picker kept its label and Send was clipped. Losing the primary action is clearly worse than truncating a secondary label.
- **Spacing and hierarchy.** The `--space-3` gap is kept, Send stays on the right in its accent colour, and the picker lines up with the left edge of the textarea. It looks the same as the `/chat` composer.

### Verdict: CONFIRM

### Non-blocking notes

- At 320–390 px the model picker trigger shows very little of the model name, and it has no `title`, so the full name is only visible once the menu is open. A possible follow-up: put the picker on its own row under `(pointer: coarse)` or at narrow widths, or add a `title` with the full label. This was already the case before this change, so it is not part of this ticket.
- evaluation-2.md's note still applies: in `expectSendWhole`, the failure message says "inside dialog" even when the container is the `/chat` `.active-conversation-panel`.
- The launcher's title input ("Assistant") gets an accent focus ring when the dialog opens, on main as well. This is not part of this change. It is only mentioned because it is the most prominent element in every phone screenshot.
- Each of the 9 tests registers its own user. Folding the widths into one test per theme would make the spec cheaper. At about 28 s per pass it is acceptable.

Evidence screenshots are saved as plain copies in `/home/matt/Development/helio/.concertino/runs/HEL-2063/evidence/skeptic-final-*.png`. The claims above rest on measured boxes and test outcomes, not on file timestamps.
