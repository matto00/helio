## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 50e385facaa8b5ffa71ef75a555876b46c9b61a6. The change dir is untracked, so I reviewed the working-tree
artifacts: ticket.md, proposal.md, design.md, tasks.md and specs/ci-production-image-build/spec.md.

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` printed `READY ... branch=task/docker-sbt-boot-fetch-429/HEL-2142`.
- Dockerfile (worktree, line "RUN cd backend && sbt --server -batch update && if [ -e /root/.cache/sbt/boot/sbt-launch ]
  ..."): step 9/11 is the inline `update` and the launcher-jar assertion. `assembly` is a separate `RUN` with no
  repository or timeout settings. design.md Context describes this correctly.
- `scripts/docker-install-sbt.sh`: the pinned SHA-256, 3 attempts, `--connect-timeout 15 --max-time 60`, backoff
  `backoff_base * (1 << (attempt-2))` = 2 s then 4 s. That matches the design's "186 s" (3x60+6). Nothing in the
  design touches the pin or the checksum logic (Non-Goals), so HEL-2138's SHA-256 guarantee for the runner and
  launcher holds.
- `.github/workflows/ci.yml:978-990`: `docker-image` has `timeout-minutes: 8` and a plain `docker build` with no
  cache. Its self-test precedent is `ci.yml:197` (`npm run selftest:docker-install-sbt`) and `package.json:32`. D5's
  wiring plan follows it.
- `.github/workflows/cd-backend.yml:46`: CD also builds this Dockerfile with plain `docker build` on a GitHub runner,
  so any Dockerfile syntax D3 adds (`RUN --network=none`) also runs in the production build path.
- `backend/build.sbt` / `project/*.sbt`: no extra `resolvers` (grep for resolvers/csrConfiguration/checksum found
  nothing), and `scalaVersion := "2.13.15"`. So `sbt.override.build.repos=true` drops no project-declared
  repository.
- Mirror fact check, one bounded curl:
  `https://maven-central.storage-download.googleapis.com/maven2/org/scala-sbt/sbt/2.0.9/sbt-2.0.9.pom.sha1` returned
  `200 40` (a 40-byte SHA-1). The mirror does serve checksum files for the failing artifact.
- sbt runner process model (host runner 1.12.5, `execRunner`): in batch mode it runs `"$@" </dev/null`. The JVM is a
  child of the bash runner, not `exec`'d. This matters for D2's per-attempt `timeout` (non-blocking note 1).
- Premise-validation (`.concertino/runs/HEL-2142/evidence/premise-validation.md`): I treated it as a claim. Its
  structural facts (step 9/11, 8-minute timeout, the HEL-2138 script and selftest wiring) match the files above. I
  did not re-fetch the CI logs.
- Placeholders: none blocking. The tasks map to every ticket AC: 429 survival (2.1/2.2/3.3), time bounds and
  budget (2.2/2.4), backoff test (3.1/3.2), dev note (4.1).

### Verdict: REFUTE

The direction is right: Central first, a Google mirror second, plus a bounded, tested retry. The pin is untouched and
no checksum setting is relaxed. But three things need revising. D1's core mechanism claim is broader than the probes
that are meant to establish it. D3 has no branch for the likely outcome of its own probe. And the spec promises a
time bound on every download, which the design does not deliver for one class of download.

### Change Requests

1. **D1/D0.2/D6: the mirror's fall-through is claimed per artifact but probed only at the metadata level.**
   D1 says "A `429` from `repo1.maven.org` then falls through to the mirror for that artifact". Coursier resolves a
   module's metadata (POM) by walking the repository list. It then downloads that module's artifacts (jars) from the
   repository that supplied the POM, with no per-jar walk to the next repository. The production log fits this: it
   shows a walk over the POM (`sbt-2.0.9.pom`). If Central serves a POM and then 429s that module's jar (a rate
   limit that starts partway through a ~100-artifact resolution), the mirror is never tried for it.

   On a D2 retry, coursier's cache is keyed by URL, so the Central POM is reused from cache and the jar is requested
   from Central again. The retry only helps if Central's limit window ends within the backoff.

   D0.2 ("for that artifact", tested on the POM) and D6 green-mirror (the fake "always 429s" every Central path) both
   test only the case where the whole IP is already limited. Neither can detect this gap. Required:
   - (a) Add a D0.2 sub-probe: Central answers the POMs but 429s `*.jar`, or 429s after the first M requests. Record
     whether coursier fetches that jar from the mirror.
   - (b) Add a matching D6 green run.
   - (c) Revise D1's wording and the Risks section to state which case D1 covers and which case D2 covers.
   - (d) If (a) shows no per-artifact fall-through, have D2 make the retry a real second source. One option: attempts
     after the first use a repositories file with the mirror first, so the module resolves to the mirror's URLs and
     cached Central POMs do not pin the jar to Central. The executor may choose the mechanism, but the design must
     name it before implementation. It must not be substituted silently later.

2. **D3: no branch for "assembly does fetch".** D3 handles only "D0.5 shows no network after `update`" (then use
   `--network=none`) and "the builder can't honour `--network=none`" (then record the evidence). It says nothing
   about D0.5 finding that assembly does fetch. That outcome is plausible for Scala 2.13.15: the compiler bridge is
   resolved by a separate resolution at compile time, not by `update`. Yet the spec scenario "assembly after
   resolution … makes no network fetch" is unconditional.

   As designed, D1's repositories settings and D0.3's timeouts are applied only inside the `update` script (via
   `SBT_OPTS` there), so a networked assembly would have no mirror, no time bound and no retry. That is the same
   failure, moved to step 11/11, and it would breach AC2. Required: name the else-branch. Either pre-resolve
   whatever assembly fetches inside the retried resolution step, so assembly really is network-free and
   `--network=none` proves it, or run assembly under the same repository configuration, timeouts and bounded retry,
   and include it in D4's arithmetic.

   Also state that `--network=none` must be checked against the CD build path (`cd-backend.yml:46`, the same plain
   `docker build`), not only the CI runner, because this Dockerfile ships to production.

3. **D4 and the spec: base-image pulls have no stated time bound.** The spec says "Every download in the image build
   SHALL have a time bound", and the ticket AC says the same. D4 lists "base-image pulls (existing)" in the budget
   but gives them no bound. The two `FROM` pulls (mirror.gcr.io in CI, docker.io in CD) are downloads in the image
   build. Their only bound today is the job timeout. Required: either bound them (for example a time-bounded,
   bounded-retry pre-pull step in the job), or narrow the spec and AC wording to the in-build fetches this change
   owns. In the second case, state explicitly that the job timeout is the pulls' only bound and why that is accepted.
   Then give the pulls a measured or bounded figure in the D4 arithmetic rather than leaving them as "existing".

4. **D6 red fidelity is ambiguous.** Main's step has no repositories file. Coursier's default list (per design
   Context) is `repo1.maven.org` plus `repo.scala-sbt.org`, and both 429'd in production. The red run puts the fake
   "in place of Maven Central". That can be read as "replace only repo1, keep the real repo.scala-sbt.org", which may
   pass instead of failing. It can also be read as "a file listing only the fake", which fails trivially because
   there is a single source. Either way the red no longer isolates "the only difference is that Central
   rate-limits". Required: state the red run's repository list exactly. It should be main's default list with every
   entry that 429'd in the production log pointed at the fake, and nothing removed. Cite the log line that justifies
   it.

   The red run also needs `-Dsbt.repository.config` and possibly `-Dsbt.override.build.repos`, which main's step does
   not pass. State that this is the only addition, and record it in `red-429.txt`.

### Non-blocking notes

1. D2: GNU `timeout`, without `--foreground`, signals its whole process group, so the child JVM should get SIGTERM.
   But sbt's shutdown hooks can delay the exit. Use `timeout --kill-after=<s>`, count the kill-after in D4, and have
   D0 or the real-sbt runs confirm that no JVM outlives a timed-out attempt. A surviving JVM would hold coursier and
   `--server` locks against the next attempt. D5's hanging stub cannot show this.
2. D6 green-retry: coursier has small internal retries of its own, so a small K could be absorbed inside attempt 1.
   Require `green-429-retry.txt` to contain D2's `sbt update attempt 1/3 failed` line and a backoff, or it proves
   nothing about D2.
3. D0: also confirm that a plain `http://localhost` repository is accepted by the 2.0.9 launcher and by lm-coursier
   (sbt rejects insecure-protocol resolvers in the build unless they are allowed explicitly). Otherwise the D6
   harness is not feasible as written, and the executor will hit this mid-task.
4. D0.3 fallback: if the JVM read-timeout properties do not reach coursier, the spec scenario "a download stalls …
   abandoned after its read timeout" becomes untrue. Revise that scenario then, not only design.md.
5. D2: give a rule for the per-attempt bound, for example at least k times the measured healthy cold `update`, so
   D4's "prefer a raise to squeezing" has a concrete floor.
6. D0.4: if a missing checksum file turns out to be accepted (coursier's common default), the mirror leg's integrity
   rests on the mirror serving `.sha1` files. Task 2.1's check should cover every artifact the resolution actually
   fetches, not a sample. The pom `.sha1` above is one data point.
