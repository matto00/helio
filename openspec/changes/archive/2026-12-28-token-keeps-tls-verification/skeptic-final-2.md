## Skeptic Report — final gate (round 0, skeptic-final-2.md)

Reviewed commit: 69157a6de58d2806fb6e4f2d103548206b50fbb2. Base c0708b141c015ce23e7e2d58ea8a79f15209826e, resolved live;
origin/main is still there. Covers both tickets of the PR.

**HEL-2281: CONFIRM. HEL-2305: CONFIRM.**

### What I verified (with evidence)

**1. What changed since a27683e14 (skeptic-final-1).** Outside `openspec/`, one file:
`scripts/check-ci-backend-selftest-leg.selftest.mjs` (`git diff --stat a27683e14 HEAD`). No product code, workflow, hook or
checker. Inside `openspec/`: both changes moved to the archive, one line in `changed-files.md`, one report, and the synced
specs. The synced specs hold the deltas, and the replaced MCP scenario now matches the behaviour.

**2. The fix is right and weakens nothing.**
- Cause reproduced: the selftest from c0708b141, run on the present `ci.yml`, fails only "shallow checkout: fails". It
  changed the first `fetch-depth: 2`, which HEL-2305 had put in `frontend`.
- The checker is unchanged and reads the checkout of the job that holds the selftest step. With `fetch-depth: 1` in
  `backend-compile` only, the checker exits 1 and names that job.
- All 17 cases and their expected messages are kept. A mutation whose text is missing from its own job now throws, which
  is stricter than before.
- It can fail: I switched off six of the checker's rules one at a time (fetch-depth, kept job, job condition, step condition,
  max-parallel, continue-on-error). Each time only the cases of that rule went red.

**3. Other CI-only scripts.** I made the merge commit GitHub would make, cloned it at depth 2, and ran every plain npm step of
the `frontend` job with CI's variables set for a pull request: 82 steps, 81 exit 0. The other one,
`check:openspec:selftest`, failed three cases that need a directory outside git, because I had put TMPDIR inside a checkout.
With TMPDIR outside: exit 0, 21 of 21. Rows: `.concertino/scratch/HEL-2281/skeptic2-ci-steps.txt` in the main checkout.
- `check:ci-complete-needs`, which another job runs: exit 0.
- `ci-sbt-selftest-needed` answers `run=true` on this PR, so `backend-compile` runs the sbt self-test. That self-test reads
  neither `ci.yml` nor `package.json`, and none of its scripts changed.
- Push to main after a squash merge, depth 2: `check:test-rules` exits 0 with the right base, 12 test files compared.
- The check and its self-test together took 7.0 s here (load 4.5 to 6).
- Not run: the job's "main result reuse" probe (it needs GitHub's API), and the backend, jest, e2e, docker and security jobs.

**4. The head as a whole.** I read the backend production diff again. The refusal is decided on the locked row, only for a
caller with a token and only when the stored password isn't empty. A rename writes the name and time only. A missing mode
counts as `verify`. The 403 text, the MCP text, the schema and the specs agree. In `CONTRIBUTING.md` the owner's note is
limited to a deleted feature or a reverted change, reviewers must check it, and the six protected subjects still need the
owner's yes. No test was removed; the one retitled test is printed as a note. The acceptance criteria traced in
skeptic-final-1 rest on code that has not changed since.

### Verdict: CONFIRM

### Non-blocking notes

- **CI has not tested this head yet.** PR #1608 is still at 7e367ee5c, and on that run the backend, jest and e2e jobs were
  cancelled. Push 69157a6de and merge only after a full green run on it.
- Read the time of the two `check:test-rules` steps in that run (limit 10 s together).
- I did not repeat the full backend run, as instructed.
