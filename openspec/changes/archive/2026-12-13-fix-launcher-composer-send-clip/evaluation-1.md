## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `a5db9740bb729a7eff31fea50009ae77e05d7aa8` against base `00b548cf42f442aa72bfa4b4750152c0b582b062`
(resolved live with resolve-review-base.sh).

### Phase 1: Spec Review — FAIL

- AC1 (Send whole and tappable at 390 px, both themes): met. Verified live: at 390 px Send ends at x=329, inside the
  body clip edge (370), in light and dark. Also fits at 320, 375, 768, 1100 and 1440 px.
- AC2 (an e2e at 390 px that fails on main and passes with the fix): only partly met. The spec is green with the fix
  (9/9 in my own run). But the 390 px light test is **not reliably red on main**. It measures before the model picker
  has rendered (see Phase 2, finding 1). With the fix reverted it passed 5 times out of 5 in my runs.
- Task 2.2 / design.md D3 asked for each assertion (containment, elementFromPoint, 44 px, desktop same row) to be shown
  failable by a targeted mutation. The executor marked 2.2 done and recorded 44 px and same row as "unmutated guards".
  That does not meet the plan, and the skipped mutation is the one that would have found finding 2. I ran it: the
  desktop same-row assertion cannot fail as written.
- Scope: only `MessageComposer.css`, the new spec and change artifacts changed. No scope creep. The spec delta
  matches the behaviour.
- CONSTRAINTS in workflow-state.md: empty. Lane constraints were respected as far as the diff shows.

### Phase 2: Code Review — FAIL

Gates, run by me in WORKTREE_PATH: `npm run lint` exit 0; `npm run format:check` exit 0; `npm test` exit 0 (root 1377
tests, frontend 12242 tests); `npm --prefix frontend run build` exit 0. New spec run in full: 9 passed (48 s).

Root cause, checked independently by measuring the ancestor chain at 390 px:

- The form is 268 px wide inside the 350 px body because of padding:
  350 − 2×20 (`.ui-modal__body` padding) − 2×(20 + 1) (`.active-conversation-panel` padding + border) = 268.
- With the fix reverted, `.message-composer` computes `grid-template-columns: 339px`. That is the implicit `auto` track
  sized to the action row (picker 260 + gap 12 + Send 67). It overflows the 268 px form. Panel scrollWidth is 359 and
  body scrollWidth is 380 against a clientWidth of 350, so the body (`overflow: auto`) clips Send at x=400 versus 370.
- With the fix the track is 268 px, the picker shrinks to 188 px, and Send ends at 329.

The measurements.md diagnosis is correct. The fix sits at the cause, is token-neutral and is one line.

The only consumer of `MessageComposer` is `ActiveConversationPanel`, which is rendered by `QuickLauncherOverlay` and
`ChatPage`, so I checked both surfaces.

On `/chat` at 390 px on main, the 339 px track also overflowed the 300 px panel card. Send poked about 39 px outside
the card border, but stayed inside `main.app-content` and the viewport, which is why that guard passes on main. The
fix also corrects this.

**Finding 1 — the launcher containment tests can pass without the picker on screen, so the red-first proof is timing
dependent.** `ModelPicker` returns `null` until the model list loads (`ModelPicker.tsx:35`). `expectSendWhole`
(`e2e/hel2063-quick-launcher-send-fit.spec.ts:96-117`) only waits for Send to be visible, then measures.

Debug probe with the fix reverted by injected CSS, at 390 px:

- Light: `picker: false`, `gridTemplateColumns: 268px`, Send right 327 → PASS.
- Dark: `picker: true`, `339px`, Send right 400 → FAIL.

Repeated with `--repeat-each=4`: light passed 4/4 and dark failed 4/4. In the first revert run, 375 light also failed
only on elementFromPoint, not on containment. That is consistent with the picker appearing mid-measurement.

The committed red-run-main.txt shows 390 light failing, so that run happened to win the race. A regression could ship
green the same way.

**Finding 2 — the 1280 px same-row guard cannot fail.** `spec.ts:150` reads Send's box before
`await expect(picker).toBeVisible()` (`spec.ts:152`). Send is therefore measured while the picker is absent.

I mutated with `.message-composer__actions{flex-direction:column}`. The picker then sits at y 548–808 and Send at
y 820–852, which is visibly stacked, yet the test **passed**. A `flex-wrap` + `flex-basis:100%` mutation also passed.

**Mutation results on a copy of the spec with injected CSS** (the copy is persisted, see Evidence):

- Revert the fix: 390 dark and 375 light/dark red; 390 light green (finding 1).
- Send `height:32px; min-height:0`: the 44 px assertion goes red at 390 px in both themes, on the launcher and on
  `/chat`. This assertion is sound.
- `::after` overlay over the action row: elementFromPoint goes red. This assertion is sound.
- Stacking the action row: the same-row assertion stays green (finding 2).

Other review items:

- No DESIGN.md [mechanical] violations: no new tokens or pixel values are introduced.
- Comment style follows CONTRIBUTING.md (the ticket prefix is allowed).
- No dead code. The spec is 158 lines.
- Per-test users; no model call.

### Phase 3: UI Review — PASS

Servers were started via start-servers.sh with the lane DB and stopped via stop-servers.sh.

- Breakpoints, launcher with the picker rendered:
  - 1440 and 1100: picker and Send share a row, body has no overflow (scrollWidth 718 = clientWidth 718).
  - 768: fits.
  - 390 and 375: fit.
  - 320: fits (body 280/280, Send 191–259).
- Both themes at 390 px fit (screenshots).
- `/chat` at 390 px: Send now sits inside the card.
- Picker label at 390 px: "Server default (cla…". The native select clips its selected label at 188 px; the full text
  is in the open list. No DESIGN.md [mechanical] rule covers this; whether the truncation reads well is a [judgment]
  call for the skeptic.
- Send is a native submit button with an accessible name; keyboard behaviour is unchanged.
- Console: only `ERR_CONNECTION_REFUSED` (the web-fonts host, which is disabled in my scratch config) and the
  pre-login 401 auth probe. Neither comes from this change.

### Overall: FAIL

### Change Requests

1. `e2e/hel2063-quick-launcher-send-fit.spec.ts:126-131` (launcher phone test): after `openLauncher`, add
   `await expect(dialog.locator(".model-picker")).toBeVisible();` before `expectSendWhole`. Better still, put the wait
   inside `openLauncher` so every caller gets it.
   - Do the same in the `/chat` test (`spec.ts:135-142`) with `page.locator(".model-picker")`.
   - Without this wait, the containment test passes on main whenever it measures before the model list loads.
2. `e2e/hel2063-quick-launcher-send-fit.spec.ts:150-152` (1280 px guard): move the Send `boundingBox()` read after
   `await expect(picker).toBeVisible()`. As written, the guard passed with the action row stacked vertically.
3. Re-run the red proof on unchanged CSS (or with the fix reverted) after 1 and 2. All four 375/390 launcher tests
   must fail, including 390 light. Replace `red-run-main.txt` with that run.
4. Do task 2.2 as planned. Mutate the 44 px assertion (for example
   `.message-composer__submit{height:32px;min-height:0}`) and the same-row assertion (for example
   `.message-composer__actions{flex-direction:column}`), show each goes red, and record this in measurements.md.
   Then drop the "unmutated guards" wording and reconcile the task 2.2 text.

### Non-blocking Suggestions

- measurements.md: add one line explaining the 268 px. It is body padding (2×20) plus panel padding and border
  (2×21), so the reader does not have to reconstruct it.
- measurements.md: note that `/chat` on main had Send overflowing its card by about 39 px, which this fix also
  corrects. The `/chat` test asserts against the clipping ancestor and viewport only, so it would not catch a
  card-overflow regression. Optionally assert containment in `.active-conversation-panel` there too.

### Evidence (persisted)

- `/home/matt/Development/helio/.concertino/runs/HEL-2063/evidence/.concertino/scratch/HEL-2063/eval/shots/eval-launcher-390-light-fixed.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2063/evidence/.concertino/scratch/HEL-2063/eval/shots/eval-launcher-390-dark-fixed.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2063/evidence/.concertino/scratch/HEL-2063/eval/shots/eval-launcher-390-dark-reverted.png`
  (fix reverted by injected CSS: Send clipped, which reproduces the bug)
- `/home/matt/Development/helio/.concertino/runs/HEL-2063/evidence/.concertino/scratch/HEL-2063/eval/shots/eval-launcher-1280-dark.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2063/evidence/.concertino/scratch/HEL-2063/eval/shots/eval-chat-390-dark.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2063/evidence/.concertino/scratch/HEL-2063/eval/shots/eval-launcher-320-light.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2063/evidence/.concertino/scratch/HEL-2063/eval/mut.evalspec.ts`
  (a copy of the spec with the `MUT` CSS-injection hook and DBG logging, used for every mutation above)

All claims rest on measured boxes and test outcomes, not on file timestamps.
