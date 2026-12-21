# Measurements (HEL-2211)

Raw runner output: `evidence/measurements-run.txt` (spec `BigQueryReadHeapSpec`, `nice -n 19 sbt -J-Xmx3g`, a plain redirect). The reading is the heap
retained after a double GC, minus the heap before the raw page was built; the raw page is dropped before the reading, as a read drops it when its page
ends. The ratio is `BigQueryRowEstimate` (schema plus rows) divided by that reading. The spec asserts every ratio is at least 1.0.

| Shape                                             | Estimate (MB) | `RestRowEstimate` of built rows (MB) | Retained (MB) | Ratio |
| ------------------------------------------------- | ------------- | ------------------------------------ | ------------- | ----- |
| narrow (1 short string, 20,000 rows)              | 8.68          | 6.85                                 | 3.95          | 2.19  |
| wide (50 short strings, 2,000 rows)               | 19.81         | 19.62                                | 13.28         | 1.49  |
| numbers (INT64, FLOAT64, 33-digit NUMERIC)        | 17.51         | 13.81                                | 10.03         | 1.75  |
| timestamps (short epoch, 20,000 rows)             | 9.69          | 7.40                                 | 4.24          | 2.29  |
| nulls (10 columns, 20,000 rows)                   | 40.74         | 38.91                                | 15.35         | 2.65  |
| long text (200,000 characters, 40 rows)           | 21.19         | 21.18                                | 10.59         | 2.00  |
| nested (repeated record, 20 elements, 300 rows)   | 2.38          | 1.24                                 | 0.66          | 3.59  |
| held schema: 10,000 short-named fields            | 2.268         | n/a                                  | 0.355         | 6.39  |
| held schema: 300 nested single-field records      | 0.068         | n/a                                  | 0.021         | 3.27  |

The lowest ratio is the wide shape (1.49), so no price was raised. The property test in `BigQueryRowEstimateSpec` asserts the estimate is never below
`RestRowEstimate.bytes` of the built row over 4,000 generated shapes (long numbers, short timestamps, control characters, nested and repeated records,
missing cells, an array in a plain column, an object in a non-record column).

## Peak while one large nested cell is rendered

One cell of 20,000 record elements (the raw cell is 30.5 MB by the `RestRowEstimate` walk) is rendered to JSON text while a sampler takes GC-settled heap
readings every 5 ms. The peak above the baseline was 9.4 MB (10.1 MB in an earlier run), against a row estimate of 7.5 MB. That peak is the transient tree
of the one cell being rendered plus the text; it is not in the estimate and is bounded by the page (8 MiB on the wire, whose parse is already reserved from
the parse pool until the page's rows are counted).
