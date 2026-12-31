## Evaluation Report — EVAL_CYCLES=2 (evaluation-7.md)

Reviewed `86c665fb1a84637710def9542ef58cb19fad9b69`: the fix for note 1 of `skeptic-final-3.md`. Since `evaluation-6.md` the only code change is one selector in `PanelLiveBadge.css`.

### Phase 1: Spec Review — PASS

Issues: none. The fix does what the note asked and nothing more. `changed-files.md` names it.

### Phase 2: Code Review — PASS

Issues: none.

| Gate | Result | Source |
|---|---|---|
| jest `features/panels` | 3,938 passed | record `badge-jest-panels` on this commit; log read |
| lint, format | pass | records `badge-lint`, `badge-format`; logs read |
| build, tokens, 86 jest tests of the badge, phone stack and story card | pass | run by me |

The full suites were not repeated: no script and no backend file changed. No new test is needed for one CSS position; jest cannot see it, and a browser test would cost more than the fault.

The new selector reaches the phone's grouped card only. The share view has the same row but shows no badge in it, and the grouped card on the desktop does not use the row.

### Phase 3: UI Review — PASS

Issues: none. On the running app I measured every badge, took only the new selector out of the same page, and measured again. Dark and light gave the same numbers.

| Badge | Without the selector | With it |
|---|---|---|
| Grouped card, 390 px: short label "Now" | 53 px from the row's start | 30 px, right after the label |
| Grouped card, 390 px: long label over 6 lines | after the label, level with its first line | after the label, level with its middle, like the info button |
| Grouped card, 390 px: table without a label | 130 px, mid-row | 8 px |
| Phone stack, 390 px: long and short title | | not moved |
| Grouped card, 1280 px: 3 badges | | not moved |
| Grid card and compact card, 1280 px | | not moved |

A member that is not live shows no badge and its row is unchanged to the eye. No sideways scroll or console errors in the grouped card at both sizes and in the phone stack.

Screenshots: `/home/matt/Development/helio/.concertino/runs/HEL-2258/evidence/eval7/grouped-p-dark.png` and `grouped-p-light.png`.

### Overall: PASS

### Non-blocking Suggestions

None. The 8 px before the badge of a member without a label is the row's normal gap, and it lines up with the table's "Filters" button.

Clean-up: my servers are stopped and the 2 accounts I created are deleted with their rows. Their ids are in the lane scratch (`eval7/created-users.txt`), because this lane's scripts have no `fixtures.sh`. Full backend suites run by me: none.
