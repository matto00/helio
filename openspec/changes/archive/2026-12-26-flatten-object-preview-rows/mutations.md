# Mutations (task 2.3)

Each mutation was applied alone, `S3ObjectPreviewColumnsSpec` and `GcsObjectPreviewColumnsSpec` were run (28 tests), and it was reverted. After the four,
`sha256sum -c` over the three implementation files answered OK. Unmutated: 28 passed, 0 failed. Every failing test below failed for both vendors.

| Mutation | Failed | Tests that turned red |
| --- | --- | --- |
| 1. Classify over the shown rows only (`detectColumns(objects.take(shown))`) | 4 | "keep a map over the whole window as one column, though the shown rows alone look like a struct"; "be refused when those names are spread over rows past the tenth" |
| 2. Skip the null columns | 2 | "show a column that starts after the shown rows, as null" |
| 3. Skip the flattening (`withColumnsOf(head, ...)`) | 10 | "preview the columns its schema and a run have" (and the NDJSON one); "keep an array as the value of its own column"; the map test; the late-column test |
| 4. `ObjectRowUnion.flatten` returns the row unflattened | 16 | the five of mutation 3; "preview a prefix source's columns ...", "preview a pattern source's columns ...", "preview a newest-file source's columns ..." |

Green before the fix, so guards: the three many-object tests (shown to fail by mutation 4), "show at most 10 rows", "say a file is truncated only when it
holds more rows than shown", and "be refused for its JSON values before anything is flattened". The last three were not mutated.
