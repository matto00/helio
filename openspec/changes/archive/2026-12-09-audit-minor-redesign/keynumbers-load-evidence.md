# Key numbers strip: load-stability evidence (cycle 2, after the owner ruling of 2026-12-09)

Ruling (ticket.md, Owner Rulings): the strip sits ABOVE the shelf. An account with key numbers lets the shelf and the
run timeline move down once by the strip's rendered height plus the one row gap that comes with its grid row, and nothing else moves; an account without key numbers
still gets 0px. The strip renders nothing while loading.

Spec: `e2e/hel2030-home-key-numbers-load.spec.ts`, 8 tests (375x812 and 1280x900, light and dark, each with a metric
account and with a no-metric account). It samples the shelf's and the run timeline card's top on every animation frame.
- Metric account: each series has exactly two values (before, after), and the step equals the strip's rendered height
  plus the page's one row gap, within 1px, for both the shelf and the timeline. Nothing moves after.
- No-metric account: no `.home-keynums` is ever rendered and each series has exactly one value (0px).

## Green (the shipped code)

| Case | timeline top | shelf top | strip height + gap | step |
| --- | --- | --- | --- | --- |
| 375x812 light and dark | 455.8 -> 590.8 | 146 -> 281 | 111 + 24 = 135 | 135 |
| 1280x900 light and dark | 393 -> 536 | 159 -> 302 | 111 + 32 = 143 | 143 |

No-metric cases: 4 of 4 pass, one value per series. 8 of 8 pass.

## Red against deliberate breaks (then restored)

| Break | Result |
| --- | --- |
| A, an extra shift: `.home-keynums { margin-bottom: 20px }` | the 4 metric tests fail, "timeline shift" Expected <= 1, Received 20; the no-metric tests still pass |
| B, a collapsing placeholder: render a 60px `.home-keynums` block when there are no numbers | the 4 no-metric tests fail ("no strip rendered", Expected 0, Received 1) and the 4 metric tests fail ("timeline shift" off by 84 / 92); 8 of 8 red |

## Earlier history (cycle 1 HEAD, strip above the shelf, no probe existed)

The same placement moved the page by 135px at 375 and 143px at 1280 (measured by the first version of this probe, which
asserted 0px and failed 4 of 4). That is now the approved behaviour, pinned as above.
