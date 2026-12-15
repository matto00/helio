## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 50e385facaa8b5ffa71ef75a555876b46c9b61a6. The change dir is still untracked, so I reviewed the
working-tree artifacts: ticket.md, proposal.md, design.md, tasks.md, specs/ci-production-image-build/spec.md, and
skeptic-design-1.md.

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` printed `READY ambient=... branch=task/docker-sbt-boot-fetch-429/HEL-2142`.
- Ground truth, re-read cold:
  - `Dockerfile`: step 9 is the inline `sbt --server -batch update` plus the launcher-jar assertion. Assembly is a
    separate plain `RUN`. Both `FROM` lines use `${BASE_REGISTRY}`, which defaults to `docker.io/library`.
  - `ci.yml:978-990`: `docker-image` has `timeout-minutes: 8` and a single `docker build` with `BASE_REGISTRY=mirror.gcr.io/library`.
  - `cd-backend.yml`: the `deploy` job has NO `timeout-minutes` (GitHub's 360-minute default applies) and runs a
    plain `docker build -t "$IMAGE" .`, so its base images come from docker.io.
  - `backend/project/plugins.sbt`: only `sbt-assembly` 2.5.0, which is on Central.
  - `scripts/check-precommit-ci-parity.mjs` exists, and the HEL-2138 self-test is wired at `package.json:32` and
    `ci.yml:197`. D5's wiring has a real precedent to follow.

#### Round 1 change requests: is each one actually addressed?

1. **Per-artifact vs metadata fall-through: addressed in substance.**
   - D1 now says plainly that it covers module metadata only, and that a jar 429 after Central served the POM is
     NOT covered by D1.
   - D0.6 adds the requested sub-probe: POM served, jar 429'd, the same-list retry, and then the order switch.
   - D2 names the mechanism required by (d) before implementation: even-numbered attempts list the mirror first,
     over an identical entry set. The rationale is that the cache is keyed by URL.
   - D6 adds the matching green run (`green-429-jar.txt`) and requires the pre-fix failure to be recorded too.
   - The spec adds a scenario, "rate-limits a jar after serving its metadata", and D5's self-test asserts the order
     switch, with an "order switch removed" mutant.
   - Every part, (a) through (d), is now in the design itself, not just re-worded.
2. **D3 else-branch: addressed.**
   - If D0.5 finds a fetch (the compiler bridge is named), the retried step pre-resolves it, and D0.5's no-network
     rerun proves it.
   - `--network=none` is used only if BOTH the CI and CD builders honour it. CD is checked by reading
     `cd-backend.yml`, not by running it.
   - The last fallback is assembly run through D2's script, counted in D4.
3. **Base-image pulls: addressed for CI. CD is disclosed as an accepted gap.**
   - D4a adds a bounded, retried pre-pull step with a per-pull `timeout` and a step `timeout-minutes`.
   - D0.10 probes whether the build then uses the local images.
   - The spec adds a CI-scoped scenario.
   - CD's pulls are explicitly left bounded only by the CD job timeout, and the reason is given. This is the "state
     explicitly" route round 1 allowed. One residual wording gap remains (non-blocking note 1).
4. **Red fidelity: addressed.**
   - D6 now gives the exact simulated list: `local`, plus Central and `repo.scala-sbt.org`, both pointed at the
     fake, with nothing removed.
   - It cites the run 49267966845 line in which `repo.scala-sbt.org` relays Central's 429.
   - It states that the only additions to main's step are `SBT_OPTS` with the repository config, the override flag,
     and the D0.7 reachability setting, applied identically to red and green.

Round 1's six non-blocking notes are all taken up:

- `timeout --kill-after` with D0.8 checking that no JVM survives.
- The green-retry run must show D2's `attempt 1/N failed` line and a backoff.
- D0.7 checks local fake-repository acceptance.
- If D0.3 fails, the stall scenario is revised in the spec, not only in design.md.
- The per-attempt bound has a floor of 2x the healthy duration (D0.9).
- Mirror checksums are checked for every fetched artifact.

#### Fresh review

- **Pin and checksums:** HEL-2138's pin and SHA-256 logic are untouched (Non-Goals). No `checksums` setting is relaxed.
  The mirror leg's integrity is checked for every artifact (D6). The ticket's "do not go back to an unpinned
  download" holds.
- **AC coverage:**
  - AC1, 429 survival with a simulation: D1, D2, D6, tasks 1.2, 2.1, 2.2 and 3.3.
  - AC2, time bounds and worst case: D0.3, D2, D3, D4a, D4, tasks 2.3, 2.4 and 2.5.
  - AC3, backoff tested: D5, tasks 3.1 and 3.2.
  - AC4, dev note: D7, task 4.1.
  - Every AC maps to a task with a stated acceptance signal.
- **Red first:** task 1.2 commits `red-429.txt` before implementation code, which is consistent with C12.
- **Placeholders:** none that block implementation. The executor's-discretion items (file names, the bridge
  pre-resolve mechanism, one repositories file or two) are each bounded by a named proof.
- **Probe-before-build discipline:** task 1.1 requires revising design.md, and the spec where a scenario changes,
  BEFORE implementing if any D0 finding contradicts D1-D4a. This is the generic else-branch for D0 outcomes.

### Verdict: CONFIRM

All four round-1 change requests are addressed in substance. The revised design is internally consistent, covers
every AC with a falsifiable acceptance signal, and keeps HEL-2138's guarantee intact. The notes below are for the
executor and the final gate; none blocks implementation.

### Non-blocking notes

1. **Spec wording vs the CD gap.** The ADDED requirement says "Every download in the image build SHALL have a time
   bound", but D4a deliberately leaves CD's docker.io base pulls bounded only by the CD job. That job sets no
   `timeout-minutes`, so the bound is GitHub's 360-minute default. Add one clause to the requirement, for example "in
   the CI docker-image job; CD's base-image pulls are bounded only by its job timeout", so the spec does not
   over-claim. The capability is CI-scoped, so this is wording, not a design defect.
2. **D0.10 has no specific else-branch.** BuildKit's `[internal] load metadata for ...` may still contact the
   registry even with the image present locally. Moby's docker driver is expected to prefer the local image, but
   this has to be probed. If D0.10 shows registry contact, task 1.1's revise-first rule applies: name the
   replacement bound (for example `--pull=false` semantics or an equivalent) in design.md before implementing.
   Do not let the pre-pull step stand as a bound that does not bound.
3. **D3's last fallback contradicts a spec scenario.** If pre-resolution proves impossible and assembly runs through
   D2, the "assembly after resolution makes no network fetch" scenario becomes untrue. In that branch, revise the
   scenario together with the design. Note also that compiling an empty source set may not trigger a bridge
   fetch, because zinc can skip it. D0.5's no-network rerun is the real proof, so do not accept a pre-resolve that
   has not been through it.
4. **D6 red list.** If D0.1 finds that the pinned launcher's default list has more than the two remote entries the
   log shows, point every remote entry that fronts Central at the fake. "Nothing removed" is the invariant to keep.
5. **Budget.** With a 2x-healthy per-attempt floor and 3 attempts, D4 will very likely require raising
   `timeout-minutes` well above 8. That is the outcome the design prefers. Measure the healthy figure from CI logs as
   well as locally (D0.9), because the CI runner is slower than this machine.
6. `tasks.md` has an empty "Standing Constraints" heading. Either fill it or drop it.
