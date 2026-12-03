## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD `a620f4e392f8faa4835613bdfddcc805066df8e5`. I resolved the base live with `resolve-review-base.sh`
(`aa05383c4e199e9897f770e60bce6a84a6a831d1`, exit 0). This change is helio-mcp only, so there was no UI step and I
started no servers. I treated skeptic-final-1.md and evaluation-2.md as claims and re-derived what follows myself.

### What I verified (with evidence)

- **Spawn-cwd guard.** `READY ambient=/home/matt/Development/helio branch=feature/bound-mcp-read-sizes/HEL-1765`.
- **Scope (AC7, C3).**
  - `git diff --stat BASE...HEAD` touches only `helio-mcp/**` and this change dir. There is no backend, schema or
    frontend change, and `helioApi/` is untouched, so internal callers keep their page sizes. For example,
    `listSourceObjects` still calls `listDataSources()` with its default of 200.
  - Line counts: `read.ts` 313, `readLists.ts` 176, `contextPage.ts` 136, `readSizeFixture.ts` 327,
    `realisticFixture.ts` 289. Every new spec file is at most 243 lines.
- **Round-1 CR1 is resolved.** The `mcp-concise-response-modes` delta now has a MODIFIED "Tool descriptions state size
  behaviour" requirement.
  - It requires the `get_workspace_context` description to say the response is paged under the cap, may hold zero
    pipelines on a large workspace's first page, and how to fetch the rest.
  - `analyze_pipeline` keeps "may exceed".
  - The shipped description matches this (`read.ts:283-291`).
  - I diffed every delta requirement against `openspec/specs/mcp-concise-response-modes/spec.md`. Each relaxed SHALL
    (unchanged full response, never-breadth, full over budget, applied semantics, descriptions) is covered by a
    MODIFIED entry.
  - `openspec validate bound-mcp-read-sizes --strict` reports "Change 'bound-mcp-read-sizes' is valid".
- **Other living specs checked for contradictions.** I grepped `openspec/specs` for the touched tools and truncation
  fields:
  - `mcp-data-source-tools` "get_dataset_rows MCP tool": still holds. Rows keep id/seq/data/updatedAt, `nextCursor`
    is absent only on the last page, and a cap cut always carries a `nextCursor`.
  - The materialized-types description requirement: still holds, because `INFERRED_SCHEMA_TYPES_NOTE` is still
    appended to both descriptions.
  - `workspace-context-assembly` is the backend route, which this change does not touch.
  - `mcp-workspace-context-request-budget` has one wording nit; see the notes.
- **Gates, re-run fresh.** I ran `npm ci` in the root and in helio-mcp first. Output is in
  `.concertino/scratch/HEL-1765/skeptic2/`.
  - `jest --maxWorkers=3 helio-mcp`: 107 suites, 1108 tests passed, exit 0.
  - helio-mcp `npm run typecheck`: exit 0.
  - `eslint helio-mcp --max-warnings=0`: exit 0.
  - `prettier --check helio-mcp openspec/changes/bound-mcp-read-sizes`: clean.
- **Independent adversarial probe.** I wrote my own probe rather than reusing round 1's. It drives the real tool
  handlers and the resource through the in-memory MCP client over the fixture API.
  - What it checks on each tool:
    - It follows `page.next`, `nextCursor` and `truncation.page.next` until they are absent.
    - Every response is at most the cap unless it is flagged.
    - `page.returned` equals the number of items, and the note names the next offset.
    - `page.next.cursor` equals `nextCursor`.
    - No page is empty while it still carries a `next`.
    - Ids come back complete, with no duplicates, in server order. Rows come back in seq order.
    - On context pages, `estimatedSizeBytes` equals the emitted length, and `applied` is true on every partial or
      offset page.
    - Reads past the end are terminal.
  - Configurations:
    - defaults on 40/70/200;
    - `limit: 500` with and without `lean`, a `tag` filter, and `limit: 1`;
    - context in both modes, plus a resume from `pipelineOffset: 3`;
    - cap 1500, and cap 3000 with 500 rows;
    - 40,000-character oversized source, pipeline and row;
    - 250 sources;
    - 400 dashboards, so the floor exceeds the cap;
    - an empty workspace.
  - Result: **NO PROBLEMS in every configuration.**
  - Default sizes: sources 18,321 (7 of 40, `stoppedBy: limit`), pipelines 11,469, rows 18,456 (50 rows, next cursor
    150), full context 24,954 at its largest page, concise 23,256, resource 23,623. The cap is 25,000.
  - Lean keys are exactly `[id,name,type,tag]` for sources and `[id,name,tag,lastRunStatus]` for pipelines. A lean
    read with `limit: 500` returns all 40 sources in 6,970 characters.
  - Evidence:
    - `/home/matt/Development/helio/.concertino/runs/HEL-1765/evidence/.concertino/scratch/HEL-1765/skeptic2/probe2.mts`
    - `.../skeptic2/probe-default.txt`
    - `.../skeptic2/probe-adversarial.txt`
    - `.../skeptic2/floor.txt`
- **Code reading.**
  - The cap holds by construction. `fitToCap` and `contextPage.largest` accept a count only after measuring its real
    rendered text.
  - The only over-cap outputs are the forced one-entity page (`oversizedEntity`) and the floor case
    (`structuralFloorExceedsBudget`). Both are flagged in the response and named in the descriptions since a620f4e.
  - The non-monotonic tail (the `next` and `note` fields vanish at the last entity) can only make a page shorter than
    necessary. It never makes a page over the cap or unmarked.
  - On a cap cut, the row `nextCursor` is the seq of the last row kept (`readLists.ts`), which matches the backend's
    `seq > cursor`.
  - The list envelope keeps every field `Paged<T>` carried at base (`items,total,offset,limit`) and adds `page`.
    `list_pipelines` changed from a bare array to the envelope. That is declared, and its one in-repo consumer
    (`scripts/verifySupport.ts`) is updated.
- **Concise drops no more structure (driver ruling, C5).** The golden diffs change only inside `truncation`:
  `estimatedSizeBytes` changes meaning, and `page` is added. In `contextBuild.ts` the only change is threading the
  offsets through.
- **Descriptions (AC5).** `list_data_sources` 1911, `list_pipelines` 1215, `get_dataset_rows` 998,
  `get_workspace_context` 3947, resource 601 characters, all at most 4096. Each names the default page size, the cap,
  the marker and the next-page args, and the relevant `offset`/`cursor`/`tag`/`lean` and context offsets. The list
  descriptions now steer to a larger `limit` with `lean` (desc.txt).
- **Red evidence is genuine.** `red-output.txt` shows 40 of 43 failing at base. The failures are per-assertion
  (size, marker, paging, lean, descriptions), except `responseCap.test.ts`, which fails at compile because the module
  is new. The 3 passes are guards that should pass at base, such as "concise still omits exactly what it omits
  today". The evaluator's 16 of 16 mutation reds are recorded.
- **AC trace.**
  - AC1: `base-sizes.txt` and the fixture header.
  - AC2: `readBounds.size.test.ts` and my probe.
  - AC3: `readBounds.paging.test.ts`, `readBounds.context.test.ts` and my probe.
  - AC4: `readLists.ts` lean maps, and `list_pipelines` limit/offset.
  - AC5: as above.
  - AC6: `files-modified.md` has DEFAULT, MEANING and NOTES sections for the PR body.
  - AC7: as above.
- **Caller-visible changes vs files-modified.md.** Everything I observed is declared: new default sizes, the
  `list_pipelines` shape change, the context first page and its budget, `truncation.page`, the meaning of
  `estimatedSizeBytes`/`applied`/`structuralFloorExceedsBudget`, the new `oversizedEntity`, and `limit`/`page` on rows.
  I found nothing undeclared.

### Verdict: CONFIRM

### Non-blocking notes

- **`mcp-workspace-context-request-budget` "Payload is byte-identical".** It says the result is identical "to the
  pre-change code's result". That phrase was written for HEL-1619's batching equivalence, and its golden test has
  been regenerated here (truncation only). A later spec sync could reword it to "identical across the batched and
  fallback paths" so the wording does not read as broken after this change. The current golden test still enforces
  the requirement's intent.
- **Request cost of a full context read.** Every context page re-runs the whole backend fan-out. A full read of the
  40/70 fixture takes 13 calls in full mode and 10 in concise mode. Per call, the request-budget spec still holds. It
  is worth mentioning in the PR body next to the 13-call note.
- **PR body.** Say 40/43 for the red run, not 39/43 as commit 093bd3373's message does. `files-modified.md` already
  says this.
- **README length.** `helio-mcp/README.md` was already over 400 lines at base; it is docs, not code.
