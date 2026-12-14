# HEL-2063 measurements (main 00b548cf4, lane backend, beta user, model picker rendered "Server default (claude-opus-4-8)")

## Reproduction (design D1): the clip reproduces in the launcher at 375 and 390 px

| width | body (.ui-modal__body) clientWidth / scrollWidth | form (.message-composer) | actions row | picker | Send right edge |
| ----- | ------------------------------------------------ | ------------------------ | ----------- | ------ | --------------- |
| 375   | 335 / 380                                        | 253 wide                 | 339 wide    | 260    | 400 (viewport 375, body clip 355) |
| 390   | 350 / 380                                        | 268 wide                 | 339 wide    | 260    | 400 (viewport 390, body clip 370) |
| 768   | 718 / 718                                        | 636 wide                 | 636 wide    | 260    | 702 (fits) |

Light and dark give the same geometry (the red run fails both).

## Root cause (candidate (a)/(c) refined, probe-confirmed)

The overflowing element is `.message-composer__actions`: 339 px wide inside a 268 px form. The picker has
`min-width: 0` and `flex: 0 1 260px`, so it was not the one refusing to shrink. The form itself is
`display: grid` with no `grid-template-columns`, so its implicit `auto` track was sized from the action row's content
(260 px picker basis + 12 px gap + 67 px Send = 339) and grew past the 268 px container. The dialog body
(`overflow-y: auto`, so `overflow-x` computes to auto) clipped the overflow: Send ended at x=400 against a body clip
edge of 370. Fix: `grid-template-columns: minmax(0, 1fr)` on `.message-composer`, so the track is definite and the
picker shrinks.

`/chat` does not clip (guard, passes on main): its container is wide enough for 339 px at 390 px.

## Red / green

- Red with the fix reverted: `red-run-main.txt` (cycle 2, `--repeat-each=2`: all four 375/390 launcher tests fail in
  both repeats, including 390 light; `/chat` 390 fails too, now that it asserts containment in the card).
- Green with the fix: 18 passed (`--repeat-each=2`).
- Mutations (task 2.2), each applied to `MessageComposer.css`, run, then reverted (CSS diff vs HEAD is empty):
  - fix reverted: containment, viewport and elementFromPoint assertions red (above).
  - `.message-composer__submit { height: 32px; min-height: 0 }`: the "44 px touch target" assertion is red in all 8
    phone tests (launcher 375/390/768 and `/chat`, both themes); the 1280 px test stays green (it does not assert height).
  - `.message-composer__actions { flex-direction: column }`: "vertical overlap of picker and Send" is red at 1280 px.

## Notes

- The 268 px form width at 390 px is body padding plus panel padding and border: 350 - 2x20 - 2x(20 + 1) = 268.
- On main, `/chat` at 390 px also overflowed: the 339 px track exceeded the 300 px panel card and Send poked about
  39 px outside it (still inside the viewport). The fix corrects that, and the `/chat` test asserts containment in
  `.active-conversation-panel` as well.

Screenshots (fix applied): `.concertino/runs/HEL-2063/evidence/launcher-{390,1280}-{light,dark}.png`.
