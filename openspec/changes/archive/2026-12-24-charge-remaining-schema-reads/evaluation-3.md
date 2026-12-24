## Evaluation Report — EVAL_CYCLES=1 (evaluation-3.md)

Reviewed commit: 1fdfbed15b8610f7a7068c6fbb8f42eb6c8d7254, against main 1d03d8b9f.

Answer to the question asked: yes. One Sleeper-sized source that is renamed in the same patch set that creates a pipeline over an inline SQL root worked
on main and does not work now, on an empty pool. In one edit order it also leaves the set half done and a pipeline permanently deleted.

### Phase 1: Spec Review — FAIL

What is right:
- The skeptic's change request is met. Undo holds every live list after the conflict check and before the first restore, a refusal is the route's 503 or 422,
  and a retry restores both edits. The two-edit cases are red first and green now; the single-edit case is updated; design, spec and SKILL say so.
- A patch-set create over existing wide roots holds its lists before the first write and reads each once. Preview gives the same verdict from the counts.

Issues:

1. **An apply can still be refused partway, on an empty pool.** `PatchSetForwardLists.inlineFits` counts only the COLUMNS an inline SQL root returned (about 2 MiB for
   any ordinary query). It does not count the rows claim that the create's own schema read takes (`SourceService` through `unit.sqlRowsClaimOr`; about
   39 MiB for a default-cap PostgreSQL read by SKILL.md). While a Sleeper-sized rename is held (about 325 of 352 MiB) that claim cannot fit, and on an open unit it does not wait.
   Probe, production pool with nothing in it, a two-column inline SQL root, an Output that maps both columns:

   | set | main | this commit |
   | --- | --- | --- |
   | preview `[rename wide, create over inline SQL]` | 200 | 400 "Server busy holding other source reads' rows ... try again shortly" |
   | apply of the same | 200, both applied | 400, the same text |
   | preview `[create over inline SQL, rename wide]` | 200 | 200 |
   | apply `[delete pipeline, create over inline SQL, rename wide]` | 200, all applied | 200 with `failure`, the delete `unrecoverable`: pipeline gone, nothing created, no rename |

   The last row is the class of defect this commit set out to close. It breaks the new spec text three ways: "a patch-set apply ... refused for a column list SHALL
   change nothing", "a preview SHALL refuse what the apply would refuse", and the older "never as busy" for a request's own charges (the server was idle, a
   retry never helps). It also contradicts design D7's "Only another request's load can then refuse it".
2. **The inline estimate refuses sets that fit.** It adds held AND save bytes of every inline root. The save part is a phase, given back when each root's save ends, so only the
   largest one is ever held. Probe on a 16 MiB pool, eight creates with one small inline REST root each: 422 "too wide" with the check, 200 with a real
   peak of 9.0 MiB when the check is switched off. At production size this needs two inline replies of about 355,000 to 480,000 columns (by the coefficients), so it is rare,
   but the answer is wrong and the spec allows too wide only for what could not fit alone.
3. **`measurements.md` does not have the undo.** It still says undo's `convertTo` was not measured, although the undo path was reworked. See the figures below.

### Heap (`-Xmx1536m`, synthetic Sleeper-sized source, production pool, one JVM each)

With the harness's usual ballast (511 MiB live):

| scenario | answers | peak above baseline (MiB) |
| --- | --- | --- |
| 1 rename apply | 200 | 454 |
| 3 concurrent rename applies | 200 x3 | 456 |
| 1 apply, create with an Output over the existing root | 200 | 65 |
| 3 concurrent of the same | 200 x3 | 117 |
| 1 apply of rename, Output and create over the source | 200 | 454 |
| 3 concurrent of the same | 200 x3 | 456 |
| 1 undo of rename and Output | **OutOfMemoryError** | over 920 |

- So holding the create's list through the apply costs nothing visible: the peaks are those of before the fix.
- One source on an empty pool, previews and applies of rename, Output, create, two creates, rename + Output + create in both orders, rename + create over a small
  inline REST root, and a delete preview: all 200. Only the inline SQL case above fails.
- Undo is NOT a regression. It reads the journal row (two copies of the list) as a JSON tree, which this change leaves alone by design. Undo of one rename
  peaks at 945 MiB here against 1,090 MiB on main's code with 255 MiB of other live data, and 983 against 1,123 MiB with none; both answer 200 there. With 511 MiB live
  this commit runs out of memory, and main needs about 145 MiB more. One such undo can still exhaust the heap on a busy instance.

### Phase 2: Code Review — FAIL (for issues 1 and 2)

Green on this commit: 1,115 specs run by me (all patch-set specs, this change's specs, and the egress specs merged from main), 0 failed, 3 canceled; `check:scala-quality`,
`check:openspec`, `check:spec-structure`, `check:schemas`, `check:migration-versions`, `check:test-temp-dir-hygiene`, `format:check`. I did not re-run the full
suite: the code has to change again. The executor's shards (15,184 passed) are read, not repeated.

No test covers an inline SQL root beside a wide edit; the inline case that exists uses a REST root, which takes no rows claim.

### Phase 3: UI Review — PASS

Lane servers and lane DB: list, rename, refresh, analyze, capabilities, context, and patch-set preview, apply and undo over the API give the same bodies as in
evaluation-2. The browser was not opened this time: no frontend file and no body changed since then.

### Overall: FAIL

### Change Requests

1. Make an apply with an inline SQL root all-or-nothing, and give preview and apply the same verdict in every edit order.
   - The rows claim the create's schema read will take must be secured, or proven to fit beside everything held, before the first write
     (`PatchSetForwardLists`, `PatchSetPipelineResolvers`). It applies to any inline root whose fetch claims rows.
   - Preferred outcome: a rename of one Sleeper-sized source plus a small inline SQL root works again, as on main. One way is to make the SQL reads while the
     edits' lists are not yet held. If that cannot be done without loosening a limit (C1), refuse up front with the too-wide refusal, never the busy text or a 400 that
     quotes it, in both orders; then state it in design D7 and SKILL.md and raise it for the PR as something main could do.
   - Red first: the four rows of the table above, with the deleted pipeline still there after a refusal.
   - Check every other claim the forward pass can take, and correct D7's "Only another request's load can then refuse it" and the table in `changed-files.md`.
2. `PatchSetForwardLists.inlineFits`: compare the sum of the held bytes plus the LARGEST save, not the sum of both. Test: several inline roots that fit only
   that way apply, and preview agrees.
3. `measurements.md`: add the undo figures (or your own), replace "Not measured: undo's `convertTo`", and say that an undo of one Sleeper-sized rename needs about 950 MiB,
   less than on main. Name it in the PR.

### Non-blocking Suggestions

- To name in the PR, as before: concise analyze, `validate-expression` and the Output check do not charge the lists their steps derive; an ordinary page of 200 sources
  costs about 44 ms more than main.

Evidence, in `.concertino/runs/HEL-2239/evidence/` of the main checkout: `evaluation-3-sql-root-head.txt`, `evaluation-3-sql-root-main.txt`,
`evaluation-3-inline-estimate.txt`, `evaluation-3-heap.txt`. "main's code" is commit 0e6ee710d (main 4d3988e12 plus test files only).
