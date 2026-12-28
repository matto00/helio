## Evaluation Report — EVAL_CYCLES=1 (evaluation-2.md)

Reviewed commit: `b918816f4` (full SHA in the verdict event), base `6c2a8d73f3579ed4ac456217ebba6676525a877a`; new since the last review: `7e5299f2e..b918816f4`.
Saved outputs are in `.concertino/runs/HEL-2299/evidence/` in the main checkout. Mine of this cycle start with `eval2-`.

### Phase 1: Spec Review — PASS

All five change requests of `evaluation-1.md` are met:

1. Dark phone banner: it now uses the saturated colour. With the plate removed both phone tests go red, dark at `color-saturated text` 1.81:1, in
   `r4-banner-plate.txt` and in my own run. With the plate back they pass. Design and ledger say the same.
2. hel2094, hel2077 and hel2096 rows: the owner-row claim is gone, and each phone case cites a fault that fails at its own check.
3. G7 rows cite complete outputs with a first error each, and say that `fault-g7.txt` was cut off.
4. Sheet motion: the Subtle entrance fault and the transparent dark `--app-overlay` (`r4-overlay-dark.txt`, red at the backdrop colour) are recorded.
5. Stylesheet guard: a multi-word value now needs exactly one colour. See Phase 2.

The suggestions were taken up too (hel1705 as keeper for the hel1632 phone cases, the G6 first error, the free-user upsell row). Task 8.1 stays open on purpose.

### Phase 2: Code Review — PASS

Gates, by the one-run rule: `commit-group11.txt` (exit 0; 14156 jest tests) was read, not repeated. The only browser code that changed
is hel2103, whose four tests passed (`r4-final-2103.txt`).

- **Guard, values of my own** (`eval2-guard-values.txt`): a temporary stylesheet with 14 bad declarations and 2 good shadows. All 14 were reported
  (two and three lengths, an alias of an alias to a size list, a size list in the colour slot, `inset` without a colour, `!important`, `clamp()`, a bare number,
  `line-height`, a nested rule, `@supports` inside a colour-scheme query, `:not([data-theme] *)`). Neither good shadow was.
- **Re-planted rows, read:** every first error in `r4-placeholder`, `r4-sentence`, `r4-margin`, `r4-mask` and `r4-single` comes from the kept check that its row names.
- **Re-planted rows, repeated by me** (`eval2-faults.txt`, patch beside it): hel2097 option rows 32px, red at `Raw height` (3 of 3); hel2042 raw value shown while
  collapsed, red at the id check (8 of 8); the banner plate, red (2 of 2). The same 13 tests passed after the revert (`eval2-reverted.txt`).

### Phase 3: UI Review — N/A

No product UI file changed. Both servers are still running.

### Overall: PASS

### Non-blocking Suggestions

- `faults.md`, "G1 hel1582 kept dark pass": "the light passes run first and pass" is wrong. `THEMES` in `e2e/support/hel1582Phone/seed.ts` is
  `["dark", "light"]`, so the dark pass is the first one and no light pass ran in `r4-overlay-dark.txt`. The proof holds, since only the dark token was changed. Remove the
  clause with the shard-weights commit.
