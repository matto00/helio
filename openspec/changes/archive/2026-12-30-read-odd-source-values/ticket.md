# HEL-2328: SQL sources: a NaN or infinite value in a decimal column makes the whole read fail

## Description

This change delivers two Medium bugs in one PR: HEL-2328 and HEL-2329. Theme: one odd value must not break a whole source.

**HEL-2328.** A PostgreSQL source with `NaN` in a float or numeric column fails with only "SQL execution failed".
`SqlRowReader.scala` turns the value into a `BigDecimal`, which can't hold NaN or infinity.

**HEL-2329: Source page: a null item in a REST reply probably crashes the preview.** When a REST reply has a `null` among
the rows shown in the preview, the source's page probably crashes, because it calls `Object.keys` on it
(`useSourcePreview.ts`; the ticket also names `deriveColumns` in `dataGridHelpers.ts`).

## Done when

HEL-2328:
- A row with NaN or an infinite value is read. The plan says what the user sees for it (an empty cell is the likely answer) and why.
- Preview, schema, run and every other reader of the same value agree.
- A test reads such rows from a real PostgreSQL.
- While there: the same line reads every NUMERIC as a double, so long decimals can lose digits. Check it, and say in the plan whether it belongs here.

HEL-2329:
- It is reproduced first, or the ticket is closed with the proof that it can't happen.
- The page shows the other rows. The plan says what a null item shows, and whether a run counts it as a row; the two agree.
- A test covers it.

## Must not

- No new text and no new control (driver). No new browser test.
- Don't change how run rows are written (`node_snapshots`) or the run registry (HEL-2258), `ci.yml`, the nightly workflow or scripts (HEL-2334). Keep the change in `SqlRowReader.scala` small (HEL-2279).
- Don't change the values of long decimals here: if that changes what users see today, it is its own ticket.
