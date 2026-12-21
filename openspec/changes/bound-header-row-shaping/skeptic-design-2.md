## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD d8f5cd794360ad8fe6ae9d74d32b9a1ab4e45104 plus the untracked change directory.

### What I verified (with evidence)

- **Round 1, request 1 (header text x rows): resolved.** D1 adds a 16,777,216-character bound, justified against a real sheet,
  with a spec scenario, red test 1.1, boundary test 3.1 and mutation 3.5. The arithmetic is right (16,777 characters at 1,000
  rows, 671 at 25,000).
- **Round 1, request 3 (draft-preview budget): resolved.** D7 and task 3.4 now agree on exact preservation.
  `ConvertFormatStep.jsonLengthLowerBound` needs only the header, the data-row count and the total field characters, as D7 says.
- **Round 1, request 2 (CPU): only partly resolved.** Task 3.3 has a pass condition and `leaves` is covered, but the chosen
  remedy (hashed maps) is defeated by the user this ticket is about. See the change request.
- Round 1's non-blocking notes are all taken up.
- **D3 length formula: correct**, checked by hand for `2.50`, `0.05`, `0.00`, zero, negative and positive scales.
- **D6:** `SourceReadLimits.integral` is the only `toBigInt` in main code, and `RestRowShape` plus `ParquetRowJson` hold the only
  `toPlainString` calls (`git grep`).
- **D2:** the four call sites are as described; the 1,000-row default and `SourceReadLimits` mapping need no route change.
- `openspec validate bound-header-row-shaping --strict` passes.

**Probe of D3a.** Scala 2.13.15, JDK 21, `-Xmx3g`, third pass of three (warm). Rows are `VectorMap`-backed as planned.
`JsonFlattener` is the live file with `leaves` folding into an immutable `HashMap`. "Same hash" names are 20-character mixes of
`Aa` and `BB`, which all have one `String.hashCode`. Rows are empty.

| input, inside every D1 limit | shape | detectMapPaths | leaves |
| --- | --- | --- | --- |
| 1,000 cols x 750 rows, ordinary short names | 0.04 s | 0.14 s | 0.15 s |
| 1,000 cols x 750 rows, same-hash names (15.0M header text) | 2.7 s | 4.5 s | 2.6 s |
| 750 cols x 1,000 rows, same-hash names (15.0M header text) | 2.0 s | 3.5 s | 2.0 s |

The third row passes at the default row cap. The reply is about 25 KB.

### Verdict: REFUTE

One point. The rest of the plan is sound and I found no other blocker.

### Change Requests

1. **D3a / source-read-limits spec / tasks 1.1, 3.1, 3.3, 3.5: the hashed maps are still quadratic when the header names share a
   hash code.** Scala's `HashMap` and `VectorMap` keep same-hash keys in one linear list. The attacker chooses the names, and
   same-hash strings are trivial to make. A reply of about 25 KB then costs about 7 to 10 s of CPU per read, more than the roughly
   3 s round 1 measured for a 9 KB reply on today's `ListMap`. This breaks the change's own requirement ("time proportional to
   their cells and names, not to the square of the column count"). It also fails task 3.3's 2 s limit, but no listed corner would
   show it. Required:
   - State a remedy in D3a. The one I measured and suggest: in the header checks, refuse a header in which more than 8 names share
     one `String.hashCode`, as a curated limit error. Real headers do not reach that by accident. With groups of 8 the same probe
     gives 0.09 s, 0.21 s and 0.18 s, and it also protects the later hashed maps (`PipelineRowJson.jsRowToRow`'s `toMap`,
     `SchemaInferenceEngine.inferFromObjects`, the engine's rows).
     A `TreeMap` for the shaped row and `leaves` is not enough alone: `detectMapPaths`' key set still took 1.1 to 1.4 s, and the
     later `toMap` about 1 to 1.4 s. It would also lose the shaped row's column order.
   - If a new refusal is added, name it in the spec requirement and in D3's order, and give it a boundary test and a mutation.
   - Add the same-hash case to task 3.3's corners, at 1,000 columns x 750 rows and 750 x 1,000.

### Non-blocking notes

- Task 3.3 measures shape, `detectMapPaths` and `leaves`. A run also does `toMap` per row, and create/refresh also fold into
  `inferFromObjects`' map. Measuring through `jsRowToRow` and `inferSchemaFromRows` would cover what a read really does.
- The legacy paged path keeps the "no row limit" form, so its cell and header-text checks apply per page to all of that page's
  rows. New writes refuse `rowShape` with `pagination`, so this is only a sentence for D2.
- `RestApiConnectorDriver.scala` is at 396 lines today, so task 2.3 has four lines to spend. Put the bounded form in
  `RestRootSelector`.
