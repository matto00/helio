## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit: `7e5299f2ea9eda7469faccb168307ab8311a91d7`, base `6c2a8d73f3579ed4ac456217ebba6676525a877a`.
Saved outputs named below are in `.concertino/runs/HEL-2299/evidence/` in the main checkout. Mine start with `eval1-`.

### Phase 1: Spec Review — FAIL

- AC1: the timing table matches the saved JSON (7577 s to 4046 s, 14 batches). The CI figure recomputes: 4320 s removed, less 149 s
  for two renamed tests, is 4171 s. The loads of the "before" batches were not saved, and `timing.md` says so.
- AC2: the ledger matches the difference of the two test lists (330 titles gone, 12 added; every file and count accounted for).
- AC3 / C1: not met for one kept case and not proven by the record for others (change requests 1 to 4).
- AC4 / C2: no assertion about access or data loss was lost. I compared the bodies of hel1028, hel1744, hel1746, hel2010, hel2077,
  hel2094, hel2096 and the glass-nav menus: each removed copy differs from its keeper only in theme or size.
- AC5: the guard misses one kind of size (change request 5).
- AC6, AC7, AC8: met. The hel2269 limit comes from saved probes (streams 7.9 s after the cards at 12x throttling), and its red run fails on
  the card's row, not on the stream count.
- Task 8.1 is open on purpose; not a finding.

### Phase 2: Code Review — FAIL

Gates, by the one-run rule: `commit-group9.txt` and `commit-group10.txt` (lint, both type checks, format, script checks, 14142 jest tests) and
`final-b01` to `b14` were read, not repeated. Only docs changed after `87f53e87a`.

Faults I planted, all reverted, tree clean:

| Fault | Result | Output |
| ----- | ------ | ------ |
| Palette marks shared pipelines `Lent` | hel2094 grantee test and phone case red at the palette row; owner-row test green | `eval1-faults-a.txt` |
| Phone sheet marker `Lent` | hel2077 phone case red at the sheet marker; grantee test green | same |
| Phone schedule chip editable for a grantee | hel2096 `evidence: light` red (`button`, not `span`); grantee test green | same |
| Ask upsell text changed | both hel1746 tests red at the upsell | same |
| Subtle sheet entrance uses the moving animation | sheet-motion test red at `subtle/light: exactly the sheet's own entrance` | same |
| Error banner loses its opaque layer | `worst gradient, light, 390px` red; **`worst gradient, dark, 390px` green** | same |
| `--card-pad: 8px 12px` in the dark theme block | **themeSizeParity green (14 passed)** | `eval1-fault-guard-two-lengths.txt` |
| The executor's `g7-faults.patch` on 11 keepers | all red, each at its own check | `eval1-faults-g7.txt` |

### Phase 3: UI Review — N/A

No product UI file changed. The servers were healthy before and after.

### Overall: FAIL

### Change Requests

1. **`error banner contrast: worst gradient, dark, 390px` cannot fail** (`e2e/support/hel2103-banner.ts`, last `GROUPS` entry). Without the plate
   the dark phone banner still reads 5.05:1 with spread 3, so every assertion passes (`eval1-faults-a.txt`; the same line is in `fault-g2.txt`).
   The removed dark 390 px groups held the saturated colour, which fails without the plate (1.81:1 at 1280 dark). So a missing plate on dark phones is
   no longer caught, and `faults.md` leaves this out: it lists only the light phone case as red. Give the dark phone case a cell that goes red (the saturated colour, or the
   white image), show it red, and correct the ledger and faults rows.
2. **`faults.md`, G7 row for hel2094 (access) is wrong.** (a) It says the owner-row test went red; it passed in `fault-g7.txt` and in my run.
   (b) The phone case in `fault-g7b.txt` stopped at `locator.click: Test ended`, waiting for the list link `Shot shared pipe (Shared)`. That is the
   hel2077 list fault from the same patch, not the palette fault; the palette was never opened. Replace the evidence with a palette-only fault
   (`eval1-faults-a.txt` may be cited) and remove the owner-row claim.
   The hel2077 and hel2096 phone cases have the same gap: their recorded faults fail before the phone sheet marker and the phone chip, which are the
   only reason those cases were kept. `eval1-faults-a.txt` shows both red for their own check; record that.
3. **`fault-g7.txt` is cut off.** It announces 72 tests, ends during the hel2094 phone case, and holds no error text or summary. Seven G7 rows (hel2033, hel1632,
   hel2035, hel2040, hel1734, hel1579, hel1656) and hel2077 rest on it, with several faults planted together, so it cannot show why a test failed. The design asks for the
   first error line per row. Add those lines from a complete run; `eval1-faults-g7.txt` has them for eleven keepers.
4. **`faults.md`, "G1 hel1582 sheet motion"**: the recorded red (`fault-g1-sheet.txt`) is the set-up line
   `expect(html).toHaveAttribute("data-motion", mode)` (spec line 51), not a motion check. Record a fault in the sheet's own motion (mine: the Subtle entrance in
   `BottomSheet.css`), and show the dark pass, kept for the backdrop colour, red once with a transparent dark `--app-overlay`.
5. **The stylesheet guard accepts a size of two to four lengths** (`frontend/src/theme/themeSizeParity.css.test.ts`, `isPaintValue`, the shadow-layer branch).
   `rest.length <= 1` allows no colour at all, so `--card-pad: 8px 12px` passes as a shadow. Every one-theme cut relies on this guard. Require exactly one colour in a
   multi-word layer and add this case to the `bad` list.

### Non-blocking Suggestions

- Ledger, hel1632 `screenshots 375` and `430`: the named keepers do not open the phone Preview tab. `hel1705-live-output-refresh.spec.ts:232-236` does; name it.
- hel1746 has one recorded fault (the pin) for a test of three subjects; `eval1-faults-a.txt` adds the free-user upsell.
- `fault-g6.txt`: the first error is `"Step actions for Filter rows" x`, not the `"Close" y` line quoted in the row.
- The file name `hel1665-home-phone-stability-dark-*` now holds light tests. The comment explains it; rename when the weights are regenerated, if cheap.
