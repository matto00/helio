## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `de1a5340789cc7c96130bb788aab716ab61a24a6`. The base was resolved live with `resolve-review-base.sh`
(`aa05383c4e199e9897f770e60bce6a84a6a831d1`, exit 0). helio-mcp only, so there was no UI step and no servers were started.

### What I verified (with evidence)

- **Spawn-cwd guard:** `READY ambient=/home/matt/Development/helio branch=feature/bound-mcp-read-sizes/HEL-1765`.
- **Scope (C3, AC7):** `git diff --stat BASE...HEAD` touches only `helio-mcp/**` and this change dir. There is no
  backend, schema or frontend change, and `helioApi.ts` is untouched, so `listDataSources`' default of 200 for
  `listSourceObjects` and the context is unchanged. Line counts: `read.ts` 313, `readLists.ts` 176, `contextPage.ts` 136,
  `responseCap.ts` 100, `readSizeFixture.ts` 327, `realisticFixture.ts` 289, and every new test is under 250. `README.md`
  went from 541 to 564 lines; it was already past 400 at base (see notes).
- **Gates, re-run fresh** (after `npm ci` in the root and in helio-mcp):
  - `jest --maxWorkers=3 helio-mcp`: 107 suites and 1108 tests pass, exit 0.
  - helio-mcp `npm run typecheck`: exit 0.
  - `eslint helio-mcp --max-warnings=0`: exit 0.
  - `prettier --check` on helio-mcp and the change dir: clean.
  - `openspec validate bound-mcp-read-sizes --strict`: valid.
- **Independent adversarial probe.** My own script drives the real tool handlers through the in-memory MCP client over
  the fixture's fake API. It follows `page.next` / `truncation.page.next` until it is absent and checks three things on
  every response: the length is at most the cap unless the response is flagged, the ids are complete with no
  duplicates, and no page is empty while it still carries a `next`. Result: **NO PROBLEMS in all 7 configurations:**
  - defaults on the 40/70/200 fixture;
  - cap 1500 (every entity oversized; every flagged page terminates, with 110 context calls);
  - an empty workspace;
  - 250 sources (context paging ends at the 200 assembled, and the note names `list_data_sources (offset: 200)`);
  - single 40,000-character source, pipeline and row entities (flagged with `oversizedEntity`; paging still complete);
  - 400 dashboards (the floor exceeds the cap; `structuralFloorExceedsBudget` is set on every page and paging completes);
  - cap 4000 on a tiny workspace.

  Offsets past the total return `returned: 0, stoppedBy: end` with no `next`, and the context clamps to the totals.
  `truncation.estimatedSizeBytes` equals the emitted length on every context page. Tag filters page over the filtered
  set. Default sizes: sources 18,321, pipelines 11,469, rows 18,456, full context 24,954 at its largest page, concise
  23,256, resource 23,623 (cap 25,000). Evidence:
  - `/home/matt/Development/helio/.concertino/runs/HEL-1765/evidence/.concertino/scratch/HEL-1765/skeptic/probe.ts`
  - `.../skeptic/probe-default.txt`
  - `.../skeptic/probe-adversarial.txt`
- **Code reading:**
  - The cap holds by construction. `fitToCap` and the context's `largest` only accept a count after measuring its real
    rendered text, and the starting count is either verified or is the flagged one-entity case. The binary search's
    monotonicity assumption can fail at the last entity, because the `next`/`note` fields disappear there. When it fails,
    the page is shorter than it could be, but it still fits and is still marked.
  - The row `nextCursor` on a cap cut is the last kept row's `seq`, which matches the backend. `DataSourceRepository.scala:1055`
    computes it as `page.lastOption.map(_.seq)` and the query uses `seq > cursor`.
- **Concise drops no more structure (driver ruling):** the golden diffs change only inside `truncation`
  (`estimatedSizeBytes`, plus the new `page`). In `contextBuild.ts`, the only change is threading the offsets through.
- **Red evidence is genuine.** `red-output.txt` shows individual test failures at base for 3 suites, failing on size,
  marker and paging, not on imports. The 4th suite, `responseCap.test.ts`, fails at compile on the missing module, which
  is expected for a new file. The mutation proofs are recorded, and evaluation-2 reports 16 of 16 mutations red.
- **Descriptions (AC5):** `list_data_sources` 1773, `list_pipelines` 1071, `get_dataset_rows` 907,
  `get_workspace_context` 3749, resource 601 characters, all at most 4096. Each names the default page size, the cap,
  `page.next`, `offset`/`cursor`/`tag`/`lean` and the context offsets. Eight other tools are over 4096 (for example
  `add_pipeline_step` and `create_pipeline`), but this diff does not touch their descriptions, so that predates it.
- **AC trace:**
  - AC1: `base-sizes.txt`, within ±25% of the ticket's sizes.
  - AC2: the probe and `readBounds.size.test.ts`.
  - AC3: the probe and `readBounds.paging.test.ts`.
  - AC4: `readLists.ts` lean maps and `list_pipelines` limit/offset.
  - AC5: as above.
  - AC6: `files-modified.md` "DEFAULT CHANGES FOR THE PR BODY".
  - AC7: as above.

### Verdict: REFUTE

### Change Requests

1. **The living spec will contradict the shipped `get_workspace_context` description: a spec delta is missing.**
   - `openspec/specs/mcp-concise-response-modes/spec.md:84-86` ("Tool descriptions state size behaviour") requires
     both tools' descriptions to state "that the full response may exceed the budget on a large workspace".
   - This change deliberately removes that sentence from `get_workspace_context` (design D8). The description now says
     "a response is never longer than 25,000 characters", and `readBounds.size.test.ts:94` asserts the old sentence is
     gone.
   - The delta `specs/mcp-concise-response-modes/spec.md` modifies the other four requirements but not this one. After
     archive, the living spec would keep a SHALL the code now provably violates.
   - **Fix:** add a `## MODIFIED Requirements` entry for "Tool descriptions state size behaviour" to that delta file.
     For `get_workspace_context` it should state that a full response is paged under the cap (and may hold fewer
     entries per page, possibly zero pipelines on a large workspace's first page). `analyze_pipeline` keeps "may exceed
     the budget" (it is unbounded). Keep the scenario that an agent can predict which mode it needs.
   - This is a spec-only edit: no code change, and `openspec validate --strict` should stay green.

### Non-blocking notes

- **PR body, field semantics:** state the changed meaning of two existing context fields alongside the default
  changes. `truncation.applied` is now also true when a page is short or the offset is not 0. `truncation.structuralFloorExceedsBudget`
  now means the non-paged sections alone exceed the budget.
- **PR body, red count:** say 40/43, not 39 (the evaluator noted this too; `red-output.txt` records 40 failed).
- **Stale comment:** `helio-mcp/src/pagingRelay.test.ts:193` still says "list_data_sources is a verbatim pass-through".
  It is no longer verbatim (envelope, `page`, cap).
- **"Never longer than" wording:** the tool descriptions say a response is "never longer than N characters" without
  naming the two flagged exceptions (`oversizedEntity`, structural floor). The README does name them, and a half-clause
  in the descriptions would make them exact.
- **Lean mode default page:** lean still uses the default `limit` (7 sources / 12 pipelines). A lean read at `limit: 500`
  fits all 40 fixture sources in 6,970 characters. The description could suggest a larger `limit` with `lean`.
- **README length:** `README.md` grew from 541 to 564 lines. It was already past 400 at base and it is docs, not code,
  so I did not treat it as a fix-in-PR violation.
- **Unrelated schema description:** `schemas/workspace/workspace-context.schema.json` (the backend route's contract)
  describes the old compact-size `estimatedSizeBytes`. It is a separate contract from the MCP context, so it is not
  in scope here.
