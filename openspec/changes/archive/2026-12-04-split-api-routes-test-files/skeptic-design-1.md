## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at worktree HEAD eb0f0225ec95991830faf51b9c32dbb5d165d5bc (the change dir is untracked, so the base tree is unmodified).
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=task/split-api-root-test-files/HEL-1976`.

### What I verified (with evidence)

- **File list and line counts (ticket.md, design table).** `wc -l` on every `.scala` file over 400 lines under the
  api root, `http`, `protocols/**` and `routes/{auth,dashboards,mcp,panels,patchsets}` gives exactly the 14 listed
  files with the listed counts (410, 417, 420, 422, 428, 485, 572, 583, 658, 678, 735, 818, 1229, 3742). They sum to
  11,597. No other file in those packages is over 400 lines.
- **Shape table.** I counted the lines before the first top-level block, the EmbeddedPostgres/Flyway use, the
  `HelioRouteTest` mixin, clean calls and `" in {` tests for each file. Every preamble matches the table, which counts
  one line higher, a consistent off-by-one in convention. Every test count matches, and so do the clean counts I could
  match: ApiRoutesSpec 130, Audit 36, ApiTokenAuth 28, GoogleOAuth 22, Mfa 19, McpRefresh 16, the two 2s and the zeros.
  The three pure files (`DataSourceProtocolSpec`, `AssistantProposalToolSchemasSpec`, `PipelineStepConfigCodecSpec`)
  start no database and do not use `HelioRouteTest`. The other 11 start their own EmbeddedPostgres and mix in
  `HelioRouteTest`.
- **ApiRoutesSpec facts.**
  - `beforeAll` is at line 69, `cleanDb()` at line 105 and the `findValidSession` override at line 134. The TRUNCATE
    text is quoted correctly.
  - `cleanDb()` also re-inserts users 99 and 98. The stubbed sessions resolve to those two users.
  - 174 tests. An awk pass over the first statement of each test found 128 that start with `cleanDb()` and 46 that do
    not, which confirms 128/46. The 46 are the categories the design names: unknown-id 404s, malformed bodies or
    imports, the `Protected routes` 401s, the shape and step catalogs, negative offset and the HEL-904 retired routes.
    The list is in the main checkout's `.concertino/scratch/HEL-1976/skeptic-design-noclean.txt`.
  - The first block runs from line 224 to 2152, as the design says.
- **Is the ApiRoutesSpec grouping decided soundly?** The design does not fix the boundaries in advance. It gives a rule
  per test (D3) and leaves boundaries to the executor:
  - A test that does not set up its own state stays with every earlier test whose writes it can observe, unless the
    executor shows it is independent.
  - The executor records this per new class, with line ranges (D1, task 2.6/2.7).
  - The inverse case (a vacuous or smaller count on a fresh DB) counts as dependence.
  - The ~10-class estimate comes from line counts (~3,500 test lines at ~350 per class), and those are correct.

  I sampled the evidence base. The 46 non-cleaning tests are validation, 401 or unknown-id probes and static catalog
  reads. PublicDashboardRoutesSpec, which never cleans, seeds fresh UUID dashboards, pipelines and panels per test
  (lines 199-260). So the "shown independent" exits the rule relies on are real, not hypothetical. This is the same
  rule 4d used, and 4d passed both gates on its first round: `skeptic-design-1.md:83` and `skeptic-final-1.md:76` in
  its archive both say CONFIRM.
- **Diff against 4d's design.** Every decision is carried over. The changes are per-file and all go in the safer
  direction:
  - The implicit-ambiguity fix is now 4d's confirmed "extend HelioRouteTest" resolution.
  - A leg over 560 s is raised at the final gate, with no hand re-partitioning.
  - The watch items for each file are named.
- **D7 name pins.** I ran `git grep -w` for each of the 14 class names, excluding the archive. That confirms the hits the
  design cites:
  - main-code scaladoc in `PipelineStepConfigCodec.scala` and `AssistantProposalToolSchemas.scala`
  - comments in `helio-mcp/src/oauth/familySeam.test.ts:3` and `e2e/auth-cookie-migration.spec.ts:130` (comments only;
    neither file reads a `.scala` path)
  - the weights file, which has a row for all 14 names
  - many spec comments
- **AC coverage.** Every AC maps to a decision and a task:
  - re-measure: 1.1
  - name and outcome multisets in shards, plus CI JUnit: D5, 1.3-1.4, 3.1-3.2
  - weights: D6, 2.10, 4.1
  - shared helpers: D2, 2.8
  - DB lifecycle per class: D3
  - name pins: D7, 2.9
  - <= 400 lines: 3.4
  - guards: 3.5
  - leg times and the HEL-1936 note: 4.2
  - PR wording and the epic-id ban: Planner Notes, C8

  Nothing is out of scope. There are no placeholders or TBDs. Open choices are delegated with a recorded acceptance
  signal.

### Verdict: CONFIRM

### Non-blocking notes

1. **Measurement errors in the ApiRoutesSpec paragraph.** It says there are 26 top-level blocks, "the other 25" and
   "about 110 tests" in the `"ApiRoutes" should` block. At the base there are **24** top-level blocks (`grep -nE '^  "[^"]*" should \{'`),
   so 23 come after the first. The first block has **78** tests (lines 224-2152) and the other 23 have 96. The line
   ranges, and therefore the class estimate, are right, so no decision changes. The executor should use its own
   task-1.2 measurement and not carry these figures into evidence or the PR.
2. **Inverse dependence ApiRoutesSpec could hide.** The fixed users 99 and 98 exist only because some earlier test
   called `cleanDb()`. Suppose the split puts some of the 46 non-cleaning tests into a class that runs no `cleanDb()`
   before them; the `Protected routes` 401s and catalog reads are the likely candidates. Those tests would then run
   with an empty `users` table. A test that authenticates through `routes()` passes the stubbed session, and any route
   that then touches a user row would behave differently. The D3 rule already covers this, but the C4 record should
   state it for each such class.
3. **The subject `"GET /api/auth/me"` appears twice (lines 2797 and 3345).** This is legal, because the titles differ.
   The redistribution table and the name multiset will show it twice; that is not a duplication defect.
4. **"Keep together" vs <= 400 lines (carried from 4d's design gate).** If D3 ever forces a dependent run of tests over
   ~400 lines into one class, it conflicts with the line-limit AC. The executor should escalate and not pick a side.
   For ApiRoutesSpec this is unlikely, because 128 of the 174 tests clean first. It is most plausible in the
   never-cleaning originals: PublicDashboardRoutesSpec, ExistenceNotLeakedRoutesSpec and PatchSetStaleCheckRoutesSpec.
5. **CI time.** About twenty extra EmbeddedPostgres starts sit on top of 4d's legs, whose slowest ran 471-532 s. Some
   leg may well cross 560 s. The design already reports that at the final gate without re-partitioning. Merging an
   original down to fewer classes, as D3's acceptance signal describes, is the lever to try first.
