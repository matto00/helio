# HEL-2116: Glyph ink guard: name the glyph on a grid or stroke error, and check round caps and joins

## Description

Two hardening gaps in the lucide glyph ink guard added by HEL-2098 (`frontend/src/features/home/ui/IconThumbnail.inkBands.test.tsx`, helper `frontend/src/test/svgInkBox.ts`).

1. **The error does not name the glyph.** When the helper refuses a glyph because its grid is not `viewBox="0 0 24 24"` or a shape sets its own stroke width, the thrown error does not say which glyph it was. Every other guard failure does. On a lucide upgrade, that means someone has to dig to find the culprit.
2. **Round caps and joins are assumed, not checked.** The ink maths adds half the stroke around the geometry, which is only right when the stroke uses round line caps and joins. If lucide ever changes them, the guard would measure wrong and still pass. Make the guard fail closed when caps or joins are not round.

`svgInkBox.ts` is at 397 lines. If this change grows it past about 400, split it in the same PR (fix-in-PR).

## Acceptance criteria

* A grid or stroke-width refusal names the glyph in its message (proved by a mutation).
* A glyph whose line cap or line join is not `round` fails the guard (proved by a mutation).
