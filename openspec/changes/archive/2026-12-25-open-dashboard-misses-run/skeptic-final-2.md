## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed commit `8023d3cd4573cd5d49f901be4102e269a46291fe` against `ecc4f0071` (confirmed in skeptic-final-1.md), and against base
`538c5bc97` (resolved live, equal to `origin/main`). Scope: what changed since round 1. The product review was not repeated.

### What I verified (with evidence)

**1. Nothing slipped in**
- `frontend`, `backend` and `schemas` have identical git tree hashes at `ecc4f0071` and at the head. `e2e/` differs only in
  `hel1566-chart-entrance.spec.ts`.
- Squash (`fce0831da`): differs from `ecc4f0071` only in three reports of the change directory.
- Archive (`624279978`): pure renames, plus `openspec/specs/pipeline-run-sse/spec.md`. The synced text matches the change's delta.
- Merge (`6be843d2e`): its tree `04d3df812` equals the one `git merge-tree` computes for the two parents, so no hand edit is in it.
  The CI, image-build and HEL-2278 files come from main.
- Last commit: the one spec, `changed-files.md` and four evidence files.

**2. The test edit**
- *Still proves its claim.* The five loads, the sampler, "the sampler saw it grow", "never drops back" and all timeouts are
  unchanged. The reset is one API call between load 0 and load 1. It does not touch the page or the sampler. The mutation that turns it red
  (`red-run/hel1566-mutation.txt`) I read, not ran.
- *Counts are honest.* I counted the requests by route with my own listener, not the shared counter: 44 charged while opening (47
  less the register call and two calls made before sign-in), 28 for the first load, 19 for the next. That gives 72 before the reset and
  4 x 19 + the reset call = 77 after it, as the spec prints.
- *Assertions are honest.* Each side is a plain total held to 90, which is stricter than any 60 s window. The reset call is counted
  although the limiter exempts it. The "no 429" check does not see the seeding calls, but those fall in the total that must stay
  at 90 or less.
- *No product problem is hidden.* The limiter was live in my runs: without a reset, a probe got its first 429 on the fifth reload.
  I then ran the same reloads with StrictMode removed from the served `main.tsx`: 16 requests a reload instead of 19, with one
  `run-events` and one `runs/latest` per pipeline. So the extra stream request per reload exists only in the dev build. Seeding three charts
  and reloading five times in about 30 s is the test's load, not a user's. Main already exceeds the limit in this test (143, read).

**3. Runs** (backend from `e2e-backend.sh lane-start`, so the reset route exists; lane database)
- The spec: 2 of 2 passed, 36 s and 32 s, 72 and 77 both times.
- ESLint and Prettier on the spec, `check:e2e-types` and `check:e2e-user-cleanup` pass.

Evidence, in `/home/matt/Development/helio/.concertino/runs/HEL-2269/evidence/.concertino/scratch/HEL-2269/sk-final2/`: `spec.txt`,
`probe.txt` (reloads with and without StrictMode), `breakdown.txt` (requests by route).

My probe spec was temporary and is deleted. Both servers are stopped; ports 7701 and 10608 are free.

### Verdict: CONFIRM

### Non-blocking notes
- `evaluation-3.md` and this report are not committed yet.
- The first load is the heaviest (28), so the "before" side has 18 requests of room. A later rise fails with a route breakdown.
