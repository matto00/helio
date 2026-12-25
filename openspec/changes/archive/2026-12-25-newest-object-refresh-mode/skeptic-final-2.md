## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed: 358755cfceac66785be4422dc79c33e3a09bb21b against base aa1568811 (resolved live; equal to origin/main by `git ls-remote`).

### What I verified (with evidence)

**Squash and merge since the round 1 review (2323c88d5)**
- `git diff --stat 2323c88d5 b2f09db4e`: three files, all in this change's folder.
- The ticket's diff has the same `git patch-id` before the merge (6f3ac786c to b2f09db4e) and after it (aa1568811 to HEAD). `git show --cc` on the merge shows no hand edit. The only file both sides touch is the connectors README.

**Acceptance criteria**, traced again in the code, not taken from round 1:

| AC | Evidence |
| --- | --- |
| `same` refresh upserts without duplicating; failure keeps prior data | `ObjectSourceRefreshGuardSpec`, and `NewestObjectSourceSpec` (source count unchanged, schema kept after a refused refresh); `NewestObjectRunSpec` keeps the last good output |
| `newest` reads only the newest object by the documented rule | `ObjectSelection.latest`: latest write time, ties to the later key. The fake bucket's content request list shows one object. The rule is in the form hint, README and spec |
| Same for GCS and S3 | One shared selection; the vendors only parse the time. One behaviour trait runs for both |
| Tests incl. no-new-object and empty prefix | `NewestObjectSourceSpec` "nothing new"; `NewestObjectReadSpec` "never zero rows" |
| Default unchanged | `same` is stored as absent; the union keeps its filter, limit and bounds in the shared page walk |

**The trap (an older file read silently)**
- `latest` never stops early. A token on page 10 gives `NewestNotCertain`; a counted match with no valid time gives `NoWriteTime`.
- The listing cannot look complete when it is not: an S3 reply that is truncated without a token, or has no `IsTruncated`, is refused, as is a GCS page with an invalid token or any unparsable item.
- A pick with a bad format, size or name, or a 403, 404 or 412, fails the read. No path selects a second object.
- The object key leaves the backend only through `objectPreview`, behind the ownership check.

**Gates, run fresh by me at this SHA**

| Gate | Result |
| --- | --- |
| Backend newest, object-source, listing, union, object-storage, S3 and GCS connector specs | 193 passed, 0 failed, 1 canceled (the opt-in heap measurement); 20 suites |
| Frontend jest, `features/sources` | 91 suites, 855 tests passed |
| typecheck, lint, format:check, check:schemas, check:openspec, check:spec-structure, check:scala-quality, check:tokens | exit 0 |
| Playwright hel587 and hel583, port 6019, lane database | 8 passed |

Not re-run: the full backend and frontend suites (the evaluator's runs) and the five mutations. I read the mutations' committed output: each fails the tests that name its behaviour.

No migration and no flag change. No touched source file is over 400 lines.

**UI.** I viewed five fresh screenshots: the form (GCS light 1280, S3 dark 390), the newest preview (light 1280, dark 390) and the single nested preview (light 1280).
- The second select uses the shared `FormField` and `Select` and keeps the form's rhythm. The hint wraps cleanly.
- The "Read <key>, written <time>" line uses text and space tokens, sits with the panel's muted text, and wraps a long key at 390 px. Both themes hold up.
- Evidence, under `/home/matt/Development/helio/.concertino/runs/HEL-587/evidence/e2e-evidence/HEL-587/`: `form-gcs-light-1280.png`, `form-s3-dark-390.png`, `preview-newest-light-1280.png`, `preview-newest-dark-390.png`.

Limit: the browser tests stub the preview answer, so no browser test reads a bucket. The backend specs cover that against loopback fakes.

### Verdict: CONFIRM

### Non-blocking notes
- Carried from round 1 and still true: a single-object JSON preview, first shown in the UI by this change, prints a nested object as JSON text where the schema lists dotted columns. The endpoint already did this. Raise it in follow-up triage as a bug.
- `evaluation-3.md` and this report are not committed yet. Committing them moves the head past the reviewed SHA.
