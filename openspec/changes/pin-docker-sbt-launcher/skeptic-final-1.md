## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD df56194ed5fc1c4cf3affc058cd4a11888c44227. The review base was resolved live with
resolve-review-base.sh (main/origin) as bd4fff4198f59098fc67044ff08a6b73b879df09. Diff: 20 files, +787/-8. No UI change,
so the design/visual step does not apply.

### What I verified (with evidence)

- **Spawn guard**: assert-cwd.sh printed `READY ... branch=task/docker-sbt-launcher-download/hel-2138`.
- **Red comes before the fix**: `git log` shows b87a56d5b (plan + evidence/probe.txt + evidence/red-repro.txt, no
  implementation files per `git show --stat`), then df56194ed (implementation).
- **AC1, root cause shown by a probe**: probe.txt quotes the 2.1.2 apt runner's `download_url`/`acquire_sbt_jar`. The
  download is `curl --fail --silent -L` with no timeouts, and its return status is ignored. red-repro.txt reproduces
  the CI text in the same order, including the 300 s thin-client wait, `cat: ...jar.sha1: No such file`, and the
  false "(shasum mismatch)". This matches the premise-validation log in ticket.md. One limit, which the evidence
  itself states: the real transient cause in CI cannot be seen because the runner's curl is `--silent`. The fix
  removes the whole class of failure, so this is acceptable.
- **The pin is correct (I checked this myself, since the self-test overrides the pinned checksum)**: I downloaded
  `https://github.com/sbt/sbt/releases/download/v2.0.9/sbt-2.0.9.tgz` and the release's published `.sha256` into
  scratch. Both say `351087fb5ad0d8b271f21b4c6f8e4912c8f6dbf81e1d06fe215bb165f14668b3`. That equals `SBT_SHA256` in
  scripts/docker-install-sbt.sh:22, and `sha256sum` of the downloaded file gives the same value. SBT_VERSION=2.0.9
  equals backend/project/build.properties. The tarball contains `sbt/bin/sbt-launch.jar` and the `sbtn-*` binaries.
- **AC2/AC3, the launcher is never fetched at run time**: I read the 2.0.9 runner from that tarball.
  `jar_file()` = `${sbt_home}/bin/sbt-launch.jar`, and `sbt_home` comes from `realpathish "$0"`, so the
  /usr/local/bin/sbt symlink resolves to /opt/sbt. Line 574 is `[[ -f "$sbt_jar" ]] || acquire_sbt_jar`, so the
  bundled jar skips the download. `isRunClient()` returns false for sbt 2.x when `--server` is passed, so no thin
  client runs and there is no 300 s wait. The Dockerfile asserts that `/root/.cache/sbt/boot/sbt-launch` is absent
  after `update`. red-repro.txt shows the old runner creating `/root/.cache/sbt/boot/sbt-launch/2.1.2/`, so that
  assertion can fail.
- **AC3, nothing unverified**: the script compares SHA-256 before `tar` runs and installs nothing on a mismatch
  (`set -euo pipefail`). The old runner's unverified launcher path is gone: there is no apt-key, no keyserver and no
  apt sbt. The self-test's Dockerfile grep checks cover this.
- **AC2, failures name their cause**: I ran `bash scripts/docker-install-sbt.selftest.sh` myself, with TMPDIR set to
  the lane scratchpad. Result: 36 `ok`, `PASS`, exit 0. The cases cover empty, HTML, truncated and wrong-checksum
  bodies (each names the expected and actual checksum and the URL), a transient failure followed by success (2
  fetches), a persistent failure (bounded at 3 fetches, names curl's error), the default bound of 3, the
  `--connect-timeout 15`/`--max-time 60`/`--fail` arguments, the pin matching build.properties, and the Dockerfile
  wiring.
- **The self-test can fail (my own mutations, in scratch)**: replacing the checksum comparison with `if false`
  produced `FAIL (10 failed)`, which reproduces the evaluator's result. Replacing the jar-present check (script line 70)
  with `if false` still produced `PASS`, which confirms the evaluator's reported gap. See note 1.
- **AC4, the image builds and runs**: evidence/docker-build.txt has the pasted build log. It shows the install line
  with the pinned SHA, `update` passing the no-launcher assertion, `assembly` succeeding, `Successfully built
  7a6ff704eb18`, `/health` returning `{"status":"ok"}`, uid helio, and an unchanged runtime stage. That output is
  specific and consistent. I independently checked its load-bearing premises (the pin, the tarball contents, how the
  runner resolves the jar). So I did not spend this lane's one allowed build re-running it. CI's docker-image job
  (ci.yml:976, a `ci-complete` need) builds the real image on the PR, so it still proves the pin end to end before
  merge.
- **.dockerignore**: `git ls-files` lists four env-like tracked files: `.env.example`, `backend/.env.example`,
  `infra/.env.deploy.example` and `backend/src/test/resources/devenv/fixture.env`. The new patterns exclude every
  untracked `.env`/`.env.*`/`*.env` file plus `scripts/concertino/` and `.concertino/`, and keep `scripts/` (which
  the new COPY needs). The excluded test fixture is not needed by `assembly` (the build evidence shows assembly
  succeeded without it).
- **CI/npm wiring**: `selftest:docker-install-sbt` is in package.json and runs as a step in ci.yml next to the other
  selftests. `npm run check:precommit-ci-parity` printed OK, exit 0. `npm run check:ci-complete-needs` printed OK,
  exit 0. `openspec validate pin-docker-sbt-launcher --type change` printed valid, exit 0. Prettier passes on
  package.json and ci.yml. Both scripts are mode 100755 in git. Line counts: 75, 134 and 67 (Dockerfile), all well
  under 400. shellcheck is not installed here, and no repo gate runs it.

### Verdict: CONFIRM

### Non-blocking notes

1. The post-extract jar-present check (scripts/docker-install-sbt.sh:70-73) is a guard that no test exercises. My
   mutation that removes it still gets PASS. It duplicates the Dockerfile's no-launcher assertion, which is the
   spec's actual guarantee and which a real build would trip. That is why I do not treat it as a blocker. A 4-line
   fixture (a correctly checksummed tarball without `sbt/bin/sbt-launch.jar`, asserting a non-zero exit and "holds
   no sbt/bin/sbt-launch.jar") would make the guard testable and close the gap.
2. `--max-time 60` applies to a 58,461,072-byte tarball, which needs a sustained rate of about 1 MB/s. GitHub-hosted
   runners clear this easily, and a slow fetch fails with a named curl (28) error after the bounded retries, so this
   is not a silent failure. Worth knowing if builds ever move to a slower network.
3. `infra/.env.deploy.example` is excluded from the build context by `**/.env.*` (the `!**/.env.example` exception
   does not match it). This is stricter than the spec wording and harmless, because the image never uses it.
4. Remaining risk, already stated in design/after.txt: dependency resolution through coursier during `sbt update`
   still downloads from Maven Central without the bounds this change adds. This ticket does not cover that.
