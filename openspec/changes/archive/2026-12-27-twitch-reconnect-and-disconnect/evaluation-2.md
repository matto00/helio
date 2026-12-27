## Evaluation Report — EVAL_CYCLES=1 (evaluation-2.md)

Reviewed at 7b83763dcc75680d03e51c71e3a74faf6238e7e0, base eafddcf19df5bb3bffc50d16fb0291ffd7d7cb20 (resolved live). Since evaluation 1 the
code change is one class on each of four buttons, plus the browser spec. Raw output is under
`/home/matt/Development/helio/.concertino/runs/HEL-2283/evidence/.concertino/scratch/HEL-2283/` (`ev2-*.txt`).

### Phase 1: Spec Review — PASS
Issues: none. No behaviour, text or contract changed since evaluation 1. C1 to C5 still hold.

### Phase 2: Code Review — PASS
Issues: none.

- Change request 1 is done: `tap-expand-44` is on both buttons of `TwitchConnectionNotice.tsx` and both of `TwitchAccountSection.tsx`. The shared
  `.source-detail-panel__preview-btn` rule is untouched.
- The red run (`red-run/tap-targets.txt`) was committed before the fix and shows 28.5px and 32.5px against the 43.75px threshold.
- The revoked-grant test now also opens the source page with the flag off, in both themes and both widths, and checks the "on record" text.

| Gate, run by me | Result |
| --- | --- |
| lint, typecheck, format:check, check:e2e-types, check:openspec, check:tokens | all exit 0 |
| jest, `features/settings` and `features/sources` | 124 suites, 1157 passed, 0 failed |
| e2e `hel2283` against the real backend, flag on for the owner tier | 18 passed |

Not repeated: backend specs and full jest. No backend, schema or fixture file changed since ad0146af5, where they passed.

### Phase 3: UI Review — PASS
Issues: none.

My own probe (`ev2-tap.txt`), which does not use the spec's helper, on Reconnect Twitch and Disconnect, each with and without an error banner below it:

| Context | Painted height | Hit height |
| --- | --- | --- |
| 390 px, touch | 28px / 32px, as before | 44.5px |
| 1024 px, touch | 28px / 32px | 44.5px |
| 1280 px, mouse | 28px / 32px | 28.5px / 32.5px (no expander, as the rule says) |

- **No neighbour is covered.** A grid of points over every link, button and field on both pages found none answered by another control. This included the source page
  without a schema, where Refresh source and Delete sit below the notice. Reconnect's expander ends where the text above it begins; that text is not interactive.
- The Retry buttons are measured by the spec itself, which passes for both.
- Screenshots at 390 px in light and dark look as they did in evaluation 1.

### Overall: PASS

### Non-blocking Suggestions

- Still open as a possible follow-up, older than this change: the shared `ConfirmInline` buttons and the other uses of `.source-detail-panel__preview-btn` stay under 44px to
  a touch.
