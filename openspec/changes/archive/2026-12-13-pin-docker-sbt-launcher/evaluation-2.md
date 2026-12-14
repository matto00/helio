## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD: be93d0e449edc76d15553e5081c6510b1f63e361 (cycle-1 HEAD df56194ed plus be93d0e44). Base bd4fff419.
Cycle 1 (evaluation-1.md) was a PASS. This cycle reviews the delta, which addresses its non-blocking suggestions 1
and 2.

### Phase 1: Spec Review — PASS
Issues: none.

What the delta touches:
- `scripts/docker-install-sbt.selftest.sh` (+10): a new fixture and three new checks.
- `scripts/docker-install-sbt.sh` (+3): header comment only, no logic change.
- `evidence/mutations.txt` (+9).
- `evaluation-1.md` and `skeptic-final-1.md` were added to git.

`Dockerfile`, `.dockerignore`, `package.json` and `.github/` are unchanged since cycle 1 (`git diff df56194ed be93d0e44` on
those paths is empty). Every cycle-1 finding on the ACs therefore still holds.

### Phase 2: Code Review — PASS
Issues: none.

I re-ran these myself:
- `npm run selftest:docker-install-sbt` passes, including the three new missing-launcher-jar checks:
  - the tarball is refused;
  - the message names `sbt/bin/sbt-launch.jar`;
  - `sbt` is not linked into the bin directory.
- These gates all return rc=0: `check:precommit-ci-parity`, `check:ci-complete-needs`, `format:check`, `check:openspec`,
  `check:test-temp-dir-hygiene`, `check:no-credential-leak` and `check:repo-integrity`. `openspec validate` reports the change valid.
- File sizes are 78 and 144 lines, both well under the ~400-line limit.

My mutations (scratch copies in `.concertino/scratch/HEL-2138/eval2`):
- **Mutation C, the one that survived cycle 1.** It deletes the post-extract `sbt-launch.jar` guard. The self-test now
  fails 3 checks and exits 1, so the guard is now failable.
- **Mutation D, new.** The guard is kept, but the `ln -sf` runs before it. The self-test fails 1 check ("runner is not
  linked onto the bin dir") and exits 1. So the new check also enforces that nothing is linked before the guard
  passes.

The header note states correctly that the self-test overrides `SBT_INSTALL_SHA256`, so only a real build proves the pin.
I verified that pin independently in cycle 1 against the release's published `.sha256`.

No new docker build: the Dockerfile and the install script's logic are byte-identical to the cycle-1 build, which
succeeded and served `/health`.

### Phase 3: UI Review — N/A
No UI trigger paths changed.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- The backoff `sleep` is still not asserted. This is acceptable, as noted in cycle 1.
