## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit: `71461d3b143efa81cc75a24cd91c96b5df35de69`, against live base `ca0b532479c1ac0ace6ec66d132fec6335edfc0f`.

### Phase 1: Spec Review — PASS
Issues: none

- **Enough heap, measured, effect shown.** 4 GB is chosen from the measurement table in design.md. The saved full build log shows `Heap Max Capacity: 4G` three times (lines 46 and 62 in `update`, line 171 in `assembly`), with no GC warning and exit success. I confirmed that build used this commit's script: `docker-sbt-update.sh` inside the build's layer `77783ec71684` has the same SHA-256 as the file at HEAD (`5c7b2951…`).
- **Builder stage only.** `Dockerfile`, `.dockerignore` and `cd-backend.yml` are not in the diff. I re-read `.Config` of the before and after images: the hashes are identical (`33d2bf35…`).
- **CI, CD and developer builds.** The default lives in the script and needs no build argument. The local build passed; the CI runner is proven only by this PR's docker-image job, which has not run yet.
- **CI fails before the heap gets tight.** `check-image-build-heap.sh` exits 1 on sbt's GC warning. That warning is present in both recent main logs that still passed.
- No scope creep. The selftest, OpenSpec validation and tasks match what was implemented.

**The design change after the design gate (marker line and per-step check): right, and necessary.** The confirmed rule was "at least two heap lines".

- The premise for changing it is true: `update` alone printed two lines in the real build log.
- I deleted only the `assembly` heap line from that real log. Two `4G` lines remain, so the old rule would pass it. The new check fails it with "the assembly step shows no 'Heap Max Capacity' line".
- I deleted both `update` lines. The check fails with the matching message.
- The marker is reliable. The two `RUN` steps are sequential in one stage, the marker text appears nowhere in the Dockerfile, and a missing marker fails the check instead of passing it.
- The change is stricter than the confirmed design, implements the same spec intent, and design.md records it openly ("Changed in execution"). The spec delta and task 3.2 agree with the code.

### Phase 2: Code Review — PASS
Issues: none

Gates I ran myself at the reviewed commit:

| Gate | Result |
| --- | --- |
| `docker-sbt-update.selftest.sh` | PASS |
| `selftest:docker-install-sbt`, `selftest:docker-prepull-base-images` | exit 0 |
| `check:precommit-ci-parity`, `check:ci-complete-needs` (and both selftests) | pass |
| `check:ci-sbt-guard`, `check:ci-backend-selftest-leg`, `check:workflow-tag-namespaces`, `check:cloud-run-cpu`, `check:dependabot`, `check:no-e2e-test-hooks-in-deploy` | pass |
| `check:openspec`, `check:spec-structure`, `check:repo-integrity`, `openspec validate --strict` | pass |
| `prettier --check` on ci.yml, the doc and the change's markdown | pass |

Not run: jest, frontend lint/build and `sbt testFull` (no matching files changed); shellcheck and actionlint (not installed here); a second full docker build (optional per the brief).

Probes of my own:

- **BuildKit prefix and CRLF endings** added to the real build log: the check still passes.
- **Empty log:** fails.
- **Real log plus a real GC warning line from main:** fails on the GC rule alone.
- **`bash -e` with `set -o pipefail` and a failing command piped to `tee`:** exits 1, so a failed build still fails its own step.
- **Mutations** (drop `-Xss4M`; put the caller's options first; remove the marker; remove `2>&1` in ci.yml): each turns the selftest red on the expected case.
- **Failed CI job log (#1590):** exit 1, and the output names the GC warning as well as the missing marker.

Commit hooks: the saved commit log ends in a full jest pass, and no bypass is disclosed or indicated.

### Phase 3: UI Review — N/A
No UI-affecting file changed.

### Overall: PASS

### Non-blocking Suggestions
- `scripts/check-image-build-heap.sh:26`: the JVM prints whole gigabytes in G, so `heap_max=4096m` gives `4G` in the log and the check fails with "got a maximum heap of 4G, not 4096M ... did not take effect", which is misleading. It fails safe. A few words in the comment at `docker-sbt-update.sh:47` ("use g for whole gigabytes") would prevent it.
- `docs/backend-image.md`, "Self-tests": the section now opens with "Their self-tests", but the new heading and heap section separate it from the scripts it refers to. "The build scripts' self-tests" reads correctly.
- `.github/workflows/ci.yml:1099`: once the PR's docker-image job is green, compare its real assembly time with the 180 s allowance. The only figure at 4 GB is local (about 90 s).
