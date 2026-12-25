## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed commit: eadaca31dce1df9b335211fdebb39aa906a81c4e, base c150c80cd8b7e280230e60391283bfe1d7315e38 (resolved live;
origin/main has no newer commit).

### What I verified (with evidence)

Acceptance criteria, each traced to code and to a test I ran:

- Union in a deterministic order: `ObjectSelection.matching` refuses any key not strictly ascending in UTF-8 byte order, and
  `ObjectUnionRead.parse` consumes a group in list order. `MultiObjectReadSpec`, both vendors.
- Column union, missing is null, clash is curated: `ObjectRowUnion` (limits over all rows, then flatten, clash check, null
  fill). Nested columns and maps are in `ObjectUnionRowsSpec`. Create gives a `fetchError`, preview a `422`
  (`MultiObjectSourceServiceSpec`).
- Bounds and explicit truncation: 200/201 objects, the 64 MiB edge, 10 pages, cap and cap + 1 (`ObjectUnionReadSpec`); the
  notice reaches create, infer, sample and run.
- Empty match is an error, with a separate text when the 10-page bound was hit.
- Single object unchanged: the `None` branches of `ObjectStorageDriverCore` keep the old calls and texts. Golden configs and
  exact request lists are pinned, and those guards were committed in ace257159, before the implementation.

Probes aimed at the risky areas:

- Permit and pool on every exit path, by reading. Each request's outcome is captured with `transform`, so the permit is
  released only after all of a group's requests end, also on a failed future. After the deadline the rows account is settled,
  so a later `charge` returns false and cannot leak. The loop stops at the next `ended()` check.
- Hostile S3 list replies. I ran a separate Java probe with the same StAX settings on bodies of up to 4 MiB: about 1.4 million
  nested tags, a huge attribute list, nested namespace declarations, many prefix lookups, character references, CDATA and
  comment runs, and a small body with a DTD. The slowest took 323 ms; none hung or overflowed the stack. Order, repeated
  token, missing token, odd sizes and oversize pages are covered by `ObjectListingSpec.scala`.
- SigV4 vectors. I computed all five signatures with an independent Python implementation from the example inputs. All five
  equal the literals in `AwsSigV4QuerySpec`, and the two S3 ones are the signatures I know from AWS's S3 examples page. I did
  not fetch the AWS pages.
- Same rows on both read paths: the SPI and the run path both go through `readUnion`; preview is the first 10 rows of the same
  read; infer reads the same row cap.
- Message content: every text in `MultiObjectMessages` is fixed or carries only numbers. No key, column, URL or upstream text.

Runs of my own:

| Check | Result |
| --- | --- |
| sbt `testOnly` (SigV4, object storage, multi-object, S3, GCS, limits, inference, run truncation) | 40 suites, 371 passed, 0 failed, 1 canceled (opt-in heap measurement) |
| jest, the changed source and pipeline UI suites | 19 suites, 167 passed |
| Playwright `hel583-multi-object-source`, `hel1628-source-sample-label` on 6015/8922, lane database, flags on | 7 passed |
| typecheck, lint, check:openspec, check:schemas | exit 0 |

For the full suite I read the evaluator's raw shard files rather than repeat it: 8 shards, exit 0, 15,315 passed, on
a343e2926. The only backend change since is one space. The kept mutation runs show the expected tests failing.

UI: I read the screenshots of the S3 form (light, 1280), the GCS form (dark, 390), the detail header (light 390, dark 1280),
the list (light, 1280) and the evaluator's `fetchError` form (light, 390). The new field uses the shared `Select` and
`FormField`, spacing matches its neighbours, both themes hold, and the long location wraps without running under Preview.
Evidence, under `/home/matt/Development/helio/.concertino/runs/HEL-583/evidence/e2e-evidence/HEL-583/`:
`skeptic1-form-s3-light-1280.png`, `skeptic1-form-gcs-dark-390.png`, `skeptic1-detail-light-390.png`,
`skeptic1-detail-dark-1280.png`.

Not verified: a successful read of a real bucket (forbidden), and the same in a browser (the egress guard refuses loopback).
Local fakes cover it at driver and service level.

### Verdict: CONFIRM

### Non-blocking notes

- `SourceDetailPanel.css`: the location chip now has small-radius corners beside the fully rounded kind chip, also for a
  single-object source whose location fits one line. It is deliberate, because a wrapped pill looks wrong, but the two shapes
  differ side by side on desktop.
- The "(all files under this prefix)" and "(pattern)" suffixes are cut off in the list's Location column at 1280 px. The
  detail header shows them in full.
