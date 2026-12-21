## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD d8f5cd794360ad8fe6ae9d74d32b9a1ab4e45104 plus the untracked change directory.

### What I verified (with evidence)

- **Round 2's request (same-hash names): resolved.** D3a adds the refusal (more than 8 names per hash code), D3 orders it, the spec
  requirement and a scenario name it, and tasks 1.1 (nine names, red), 3.1 (eight load), 3.3 (both corners) and 3.5 (mutation) cover it.
- **Probe of the plan as written.** Scala 2.13.15, `-Xmx3g`, third pass of three. `VectorMap` rows, the live `JsonFlattener` with only
  `leaves`' `ListMap` changed to a `HashMap` (confirmed by diff). Each time covers shape, `detectMapPaths`, `leaves` + `toMap` for
  every row, and a second `leaves` pass folded as in `inferFromObjects`:

  | admitted corner | time |
  | --- | --- |
  | 1,000 cols x 750 rows, same-hash groups of 8 | 0.86 s |
  | 750 cols x 1,000 rows, same-hash groups of 8 | 0.87 s |
  | 30 cols x 25,000 rows, short names | 0.40 s |
  | 750 cols x 1,000 rows, 22-character names, shared prefix | 0.53 s |
  | 1,000 cols x 16 rows, 1,000-character names, shared prefix | 0.02 s |

  All are under task 3.3's 2 s. I did not measure retained size; task 3.3 does, with a pass condition.
- **D3a's reasoning for a refusal over another map: right.** A `java.util.HashMap` or `TreeMap` fixes only the map it replaces. The
  names also reach `detectMapPaths`' `toSet`, `jsRowToRow`'s `toMap` and `inferFromObjects`' accumulator, all immutable Scala hash
  collections (read in the code). Only FULL hash equality makes those linear: their hash scrambling is one-to-one, so near-collisions
  do not help an attacker, and the check on `String.hashCode` is the right one.
- **Bounds count rows built.** D1, D2, the spec ("the smaller of the row limit and the rows the reply has") and task 3.1 agree. The
  900 x 500 sheet at `rowCap` 25,000 is 450,000 cells, so it loads. "Lower the row cap" therefore really works as advice.
- **Messages.** D4, the spec and task 3.2 agree: each says what to do, none holds a cell value or column name. The existing duplicate
  message, not a bound, still echoes at most 100 characters.
- **Read paths.** All `rowShape` call sites are in the plan: driver lines 210, 281 and 324, and preview line 96. Line 381 passes no shape.
- **D6, D7, D5.** `isLimitError` is the single mapping point. `jsonLengthLowerBound` needs only counts. The migration's `malformed`
  text is separate from its exception log, as D5 assumes. The driver is at 396 lines, as task 2.3 says.
- **All 7 acceptance criteria map to a task.** `openspec validate bound-header-row-shaping --strict` passes.

### Verdict: CONFIRM

### New class of problem, not a gap in this plan: can be split off

**`JsonFlattener` repeats a parent key in every nested path.** It builds `prefix.key` for each nested leaf, so one long key over a large
nested object costs key length x child count. This needs no `rowShape`: a plain REST source has it today, and it came from HEL-599, not
HEL-504. Measured on a plain object with 20,000 children:

| parent key length | body | allocated by flattening |
| --- | --- | --- |
| 10 characters | 204 KB | 30 MB |
| 2,000 characters | 205 KB | 101 MB |
| 20,000 characters | 223 KB | 788 MB |

The paths are held together while a row is flattened. By extrapolation (not run), a 1 MB key over 100,000 children is a reply of about
2 MB and about 100 GB of paths. The parse estimate does not see it. It belongs in its own ticket, labelled a bug, Medium or above. It needs
its own decision on what a nested path may cost, and it touches every REST source, so do not add it here. It does not weaken this change:
header-row names are held to 1,000 characters, and this change does not make nested cells worse.

### Non-blocking notes

- Spec wording: "flattening the rows MUST take time proportional to their cells and names" is not true of a cell that is itself a large
  nested object, for the reason above. Say "work in the column count MUST be linear", or limit the sentence to scalar cells.
- Inference today never reads `rowCap`. When it starts to, a stored `rowCap` outside the allowed range should give the curated error
  `SourceReadLimits.rowCap` already gives a run, not a silent clamp. Preview is the same.
- The red test for the 1,000-column limit needs 750 rows or fewer, or the cell limit could hide its mutation. The same care applies to
  each check in task 3.5: only one bound should be over in each test input.
