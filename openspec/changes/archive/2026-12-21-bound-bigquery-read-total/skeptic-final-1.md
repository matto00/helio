## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `23cc54c10d8b98e358a0566feb7c315eb8079e59` against `88ca5c2ec5bfad1c46bf2025b1699fc8d4262148` (resolved live).
Backend only: no UI review, no servers started. Raw outputs: main checkout, `.concertino/runs/HEL-2211/evidence/skeptic-final-*.txt`.

### What I verified (with evidence)

**Acceptance criteria**

| AC | Evidence |
| -- | -------- |
| Stops with a clear message past a total, in both modes | `BigQueryHeldRows.take` checks the budget before a row is built; `query` and `table` both go through `BigQueryReader.keep`. `BigQueryReadTotalLimitSpec` passes at the real 192 MB in both modes. The text is recognised by `isLimitError` and maps to 422 or a named run error. |
| Held memory counts against the shared pool while pages arrive | `account.charge` runs per row. The spec reads the pool when page two is requested and it equals the schema plus page one. Preview, refresh and `/infer` take a `RowsUnit` too. |
| A test with several in-limit pages fails on today's code | With both the budget check and the charge disabled, all 4 tests of the spec fail with the reasons in the committed `red-run.txt` ("returned rows instead of stopping"; "90112 was not greater than or equal to"). `skeptic-final-mutation-both-off.txt`; line restored. |
| Ordinary multi-page reads still work | The flow spec passes in both modes. My probe: 25,000 rows x 8 columns over three 10,000-row pages, production limits, returns 25,000 rows with `truncated=true`; 24,999 rows x 20 columns works in both modes. |

**Attempts to break it** (temporary spec, removed)

- *Underestimating shape.* 12 row shapes the change did not measure (CJK, empty strings, wide floats, 38-digit BIGNUMERIC, big exponents, passed-through
  objects and arrays, repeated columns), plus 20,000 random malformed or nested cells. The estimate is never under `RestRowEstimate`, and the ratio to
  retained heap is at least 1.0 everywhere (lowest: 1.01 for long CJK text, 1.17 for BIGNUMERIC). A first probe run showed ratios under 1.0. That was my
  measurement: no warm-up, and the raw page was built in the measuring frame. With a warm-up and a separate build frame it did not reproduce.
- *Earlier pages kept alive.* Live heap at each page request grows by about 17 MB per page (the built rows, against about 40 MB estimated) and the parse pool
  is at 0, so the previous page's parsed tree is freed. `skeptic-final-probe3.txt`.
- *Race at the deadline.* 150 concurrent reads with 5 to 175 ms deadlines over 6 pages: 112 complete, 38 timeouts, no other text, all pools and slots at zero.
- *Competing reads on a small rows pool.* 12 reads: 2 succeed, 10 get the recognised busy refusal, everything given back.
- *A dense but ordinary page.* The densest realistic BigQuery cell prices a full 8 MiB page at about 241 MB, under the 384 MB density budget, so the new
  check refuses no ordinary page.
- *Code reading.* The `held.close()` then `reads.finish()` order, the `ended` check after every issue result, the body-limit rewrite, the claim equality with
  `rootClaim`, and the principal for `/infer` and `/test` are correct. `backend/src` is unchanged since the evaluated SHA `fae281248`.

**Gates, run by me**

- 131 suites (BigQuery, row cap, large read, source rows, read limits, all `services.sources` and `api.routes.sources`): 1200 passed, 0 failed, 11 canceled.
  `skeptic-final-regression.txt`
- `check:openspec`, `check:spec-structure`, `check:scala-quality`, `check:repo-integrity`, `format:check`, `check:no-credential-leak`: rc 0.
- I did not re-run the remaining backend shards; I rely on the evaluator's record for them.

### Verdict: CONFIRM

### Non-blocking notes

- One full-size amplified nested cell (8.1 MB on the wire, 41 M characters of text) peaks at about 142 MB while it is rendered, against a 121 MB charge. This is
  the disclosed uncounted transient. It is covered in part by the page's parse reservation and lasts for one cell; `measurements.md` measures only a smaller one.
- `BigQueryConnectorDriver.withReader`: a short comment that `held.close()` must come before `reads.finish()` would protect the order (the evaluator says the same).
- `PerPrincipalBusyMessage` says "the account that owns this source's connector"; a BigQuery source has no connector. Understandable, slightly off.
