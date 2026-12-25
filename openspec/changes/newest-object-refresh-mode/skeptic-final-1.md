## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed: 2323c88d5b224bedc2d10483a4a9004391d62d59 against base 6f3ac786c (resolved live; origin/main has nothing newer).

### What I verified (with evidence)

Read the whole production diff, the new backend tests, the spec deltas and the committed red and mutation output.

Acceptance criteria:

| AC | Evidence |
| --- | --- |
| `same` refresh upserts without duplicating; failure keeps prior data | `refreshGcs`/`refreshS3` write `inferred_schema` only on `Right`, by `source.id`. `ObjectSourceRefreshGuardSpec` (single and prefix, both vendors, refused read and refused listing) and `NewestObjectRunSpec` "keep the last good output" ran green |
| `newest` reads only the newest object by the documented rule | `ObjectSelection.latest`: latest write time, ties to the later key in byte order. Tests assert the exact content request list. The rule is in the form hint, connectors README, API skill and spec |
| Same behaviour for GCS and S3 | One shared selection; vendor code only parses the time. One behaviour trait runs for both vendors |
| Tests incl. no-new-object and empty prefix | `NewestObjectSourceSpec` "nothing new"; `NewestObjectReadSpec` "never zero rows" |
| Default unchanged | `same` is stored as absent; stored configs re-encode byte for byte; the union path keeps its filter, order check, early stop and bounds |

The trap (an older file read silently), traced in the code:
- `latest` has no early stop. A token on page 10 gives `NewestNotCertain`, also with no match so far; exactly 10 pages is accepted.
- A counted match with a missing or invalid time gives `NoWriteTime`. A skipped placeholder's bad time does not matter.
- A bad extension, size, 403, 404 or 412 on the pick fails the read. No code path selects a second object.
- The connection test (`first`) and reads (`select`) share `latest`.

Where the key can appear: `FetchOutcome.newestObject` has one consumer, `objectPreview`, reached only after `findByIdOwned`. The run path does not read it.

Fresh gates, run by me:

| Gate | Result |
| --- | --- |
| Backend newest, guard, union, listing and single-object specs | 132 passed, 0 failed, 1 canceled (the opt-in heap measurement); 15 suites, executed and not served from cache |
| Frontend jest, `features/sources` | 91 suites, 855 tests passed |
| typecheck, lint, format:check, check:schemas, openspec, spec-structure, scala-quality, tokens | exit 0 |
| Playwright hel587 and hel583, port 6019, lane database | 8 passed |

Mutations: I did not re-run the five. Their committed output shows each failing the tests that name the behaviour (tie, early stop, page bound, next-newest, `updated`).
The full backend suite and full frontend jest are the evaluator's runs, not repeated.

No migration, no flag change, and no source file touched is over 400 lines.

UI, screenshots viewed in both themes at 1280 and 390 px:
- The second select uses the shared `FormField` and `Select`, with the same rhythm as its neighbours. The hint wraps cleanly.
- The "Read <key>, written <time>" line uses text and space tokens, matches the panel's muted text, and wraps a long key at 390 px.
- Light and dark match. No sideways overflow.
- Evidence, under `/home/matt/Development/helio/.concertino/runs/HEL-587/evidence/e2e-evidence/HEL-587/`: `form-gcs-light-1280.png`, `form-s3-dark-390.png`, `preview-newest-light-1280.png`, `preview-newest-dark-390.png`, `preview-single-nested-light-1280.png`.

Limit: the browser tests stub the preview answer. No browser test reads a bucket; the backend specs cover that against loopback fakes.

### Verdict: CONFIRM

### Non-blocking notes
- Single-object JSON preview: this change first shows it in the UI, and a nested object appears as JSON text where the schema lists dotted columns. `nested-json-flattening` says no preview column holds a nested object. The endpoint already did this, and design.md records it. A correct fix is not a one-liner: REST classifies map paths over the full batch, while this preview reads about 10 rows. Make sure it is raised in follow-up triage as a bug, not lost.
- `useSourcePreview` drops an answer by source id, not by request. Leaving a source and returning while its first preview is still running lets the older answer settle over a newer one. It is the same source's data, so the effect is small.
