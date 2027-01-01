## Evaluation Report — EVAL_CYCLES=1 (evaluation-5.md)

Scope: the size check of cursor numbers, at head `7cfb70aa84c06a280dd903a9df429bd70f66e2b5`; everything before is covered by evaluation 4 and final
review 3.

### Phase 1: Spec Review — PASS

- D4 in `design.md` states the limits, and they match the code. `changed-files.md` is up to date.

### Phase 2: Code Review — FAIL

- Numbers from a database are checked for size before they are converted. Values a real column holds read as before.
- One issue, below.

### Phase 3: UI Review — N/A

No UI file, route, schema or spec changed.

### Overall: FAIL

### Change Requests

1. `SqlCursorValue.parse`: read a number's text without dividing once for each trailing zero, and give the same value object as before.
