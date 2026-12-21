## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed d86eceb8558bdd37db8a5720ad67a0efa994dabf against a7ba9e3e5 (origin/main, fetched again at the end, unmoved). I read
the whole production diff and the parser, child-process, hostile-file, Parquet-rows, envelope and CSV-width specs. All
probes ran in a detached worktree at this commit, since removed. No UI or route changed, so no servers and no browser.

### What I verified (with evidence)

**Acceptance criteria**

| Criterion | Evidence |
|---|---|
| Each format gives the same row shape | `ObjectFormatParser.parse`, then `inferSchemaFromRows`. The specs pass, and I parsed 40 pyarrow files of my own through it |
| Explicit format beats extension; an unknown one is a curated error | `ObjectFormat.resolve` and its tests |
| Malformed content gives a curated `fetchError` | `ObjectFormatEnvelopeSpec`, through the real `CreateSourceEnvelope.build` |
| Unit tests per format, malformed input included | 253 of 253 passed at this head (`formats.*`, `Csv*`, `SchemaInference*`, `ContainerJvm*`, `sources.*Csv*`) |
| Existing CSV path unaffected | differential run below |

**CSV, old code against new.** I ran the base commit's own loader and its `SchemaInferenceEngine` beside the new ones on
400,000 random inputs (quotes, commas, LF, CR, CRLF, BOM, form feed, U+2028, ragged rows). Rows, inferred schema (bytes and
string overloads) and preview headers: 0 differences. Preview rows equal the old rows cut to the header width. The UI already
showed only header columns (`SourceDetailPanel.tsx` 150-155), so only raw API and MCP previews of ragged files lose the
surplus cells. The one new refusal is a header with more than 300,000 columns and no rows, which is intended.

**Hostile Parquet.** 900 byte-mutated files (footer and pages; eight of the plain fixtures, an encrypted one, two of
mine) with the default settings and a 1,536 MB parent heap:
0 throws, 0 child processes left, 0 temp dirs left, worst case 483 ms, and only three outcomes (rows, not valid, unsupported).
A 639-byte list bomb, a 524-byte file decoding to 250 MB and a 3-million-row file all give the limits message in under 0.6 s.

**Parent memory.** I gave each shape a shrinking heap. Dense JSON numbers, escapes, CJK text, nested objects, 7.8 million
blank NDJSON lines, one line of 15 million commas, a 300,000-column header and a full 15 MiB CSV all finish in a 160 MB heap
(15 MiB of blank CSV lines is refused there). A Parquet file whose output is just under 40 MiB of CJK text needs between 256
and 384 MB, inside the 384 MB per-read budget.

**Deploy change.** I built the image from this head, with the production ENTRYPOINT flags at `-m 3g`: MaxHeapSize 1610612736
and InitialHeapSize 1073741824, so the heap is still 1,536 MB. The exact CI command returned `rows=3` for snappy and zstd; the
two memory-exhausting files gave the limits message. Both deploy paths say 3Gi, `check-cloud-run-cpu` and its self-test pass,
and no stale 2 GiB statement is left outside the living specs, which the deltas replace without dropping a scenario. The new
`main` classes do not disturb `sbt run` or the jar: both main classes are pinned in `build.sbt`. The image is removed.

**Do the tests fail when behaviour breaks?** I made seven breaks at once. Six turned their own tests red (11 failures): the
data-line cut-off, the wide-header refusal, the empty environment, the kill on timeout, the final kill, and the CSV row cap.
The seventh, a wrong INT96 value, stayed green (note 1).

**Messages.** Every `Left` is a fixed template. The only echoed input is the caller's own format name, cut to 40 characters
with control characters removed.

### Verdict: CONFIRM

### Non-blocking notes
1. MINOR: no committed fixture covers INT96 timestamps or unsigned integers, so a break there would pass. I checked both by
   hand and they are correct at this head.
2. MINOR: a valid file with a FLOAT16 column, or with no columns, is reported as "not a valid Parquet file" instead of
   unsupported. parquet-hadoop 1.13.1 does not know FLOAT16.
3. MINOR: a TIME column comes out as its raw stored number, with no unit. The design does not mention TIME.
4. MINOR: JSON or NDJSON that starts with a UTF-8 byte order mark is refused as invalid JSON, with no hint of the cause.
   Worth deciding before HEL-564 and HEL-568 use this layer.
5. `evaluation-2.md` and this report are untracked, so commit them with the change dir. The PR body must call out the memory
   change and its cost (C4).

### Not proven here
- The new CI step has not run on GitHub.
- I did not run the full backend `testFull`. CI must be green on this head before the merge.
