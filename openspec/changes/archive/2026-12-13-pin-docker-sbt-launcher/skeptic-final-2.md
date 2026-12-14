## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD be93d0e449edc76d15553e5081c6510b1f63e361. I resolved the base live with resolve-review-base.sh:
bd4fff4198f59098fc67044ff08a6b73b879df09. The diff is 22 files, +986/-8. There is no UI change, so the design and
visual step does not apply. The only untracked file is evaluation-2.md, which the evaluator wrote.

### What I verified (with evidence)

- **Spawn guard**: assert-cwd.sh printed `READY ... branch=task/docker-sbt-launcher-download/hel-2138`.
- **Red committed before the fix**: in `git log`, b87a56d5b adds only plan files plus evidence/probe.txt and
  evidence/red-repro.txt (checked with `git show --stat`). df56194ed then adds the implementation, and be93d0e44
  adds tests and comments.
- **AC1, root cause probed**: probe.txt quotes the 2.1.2 apt runner's `download_url`, which runs
  `curl --fail --silent -L` with no timeouts, and `acquire_sbt_jar`, which ignores the return status of both
  downloads. red-repro.txt reproduces the CI text sequence and the 301 s thin-client stall: a missing .sha1 leads to
  `cat: No such file`, then to empty shasum input, then to the false "shasum mismatch". This matches the
  premise-validation log quoted in ticket.md.
- **The pin is real (checked independently, because the self-test overrides it)**: I downloaded
  https://github.com/sbt/sbt/releases/download/v2.0.9/sbt-2.0.9.tgz and its published `.sha256` into scratch.
  `sha256sum` of the tarball and the published value both read
  `351087fb5ad0d8b271f21b4c6f8e4912c8f6dbf81e1d06fe215bb165f14668b3`, which equals `SBT_SHA256` in
  scripts/docker-install-sbt.sh. The file is 58,461,072 bytes. `tar -tzf` lists `sbt/bin/sbt-launch.jar` and `sbt/bin/sbt`.
  `SBT_VERSION=2.0.9` equals `sbt.version` in backend/project/build.properties.
- **AC2/AC3, no launcher fetch at run time and no thin client**: I read the runner that ships in the pinned tarball.
  It sets `sbt_home` from `realpathish "$0"` (line 105), so the /usr/local/bin/sbt symlink resolves to /opt/sbt.
  It sets `sbt_jar="$(jar_file)"`, which is `${sbt_home}/bin/sbt-launch.jar` (lines 128 and 638). It calls
  `acquire_sbt_jar` only when that file is missing (line 574). With `--server`, `use_sbtn=0` (line 759), and the
  sbt 2.x branch of the client check then returns false (lines 873-877), so no sbtn runs and there is no 300 s wait.
  `download_jar` is `$HOME/.cache/sbt/boot/sbt-launch/...` (line 164), which is exactly the path the Dockerfile
  asserts is absent. after.txt section C shows that the old runner creates this path, so the assertion can fail.
- **AC3, nothing unverified**: the script compares the SHA-256 before `tar`, under `set -euo pipefail`. On a
  mismatch, `continue` skips the install, and once the attempts run out the script exits 1. apt-key, the keyserver
  and apt sbt are all removed from the Dockerfile.
- **AC2, bounded named failures**: I ran `bash scripts/docker-install-sbt.selftest.sh` myself and got 39 `ok` and
  `PASS`. This includes the three new missing-launcher-jar checks.
- **Failability by mutation (my own mutants, in scratch, run through the self-test's argument)**:
  - M1 removes the post-extract jar-present guard (the 4-line `if [ ! -f .../sbt-launch.jar ]` block). Result:
    `FAIL (3 failed)`, all three of them nojar checks. This closes the gap that round 1 noted (that mutant passed then).
  - M2 replaces the checksum comparison with `if false`. Result: `FAIL (10 failed)`.
  - M3 forces a single attempt. Result: `FAIL (4 failed)`: transient retry, the 2-fetch count, the 3-fetch bound
    and the default bound.
  - M4 strips `--connect-timeout`/`--max-time`. Result: `FAIL (2 failed)`.
- **AC4, the image builds and runs**: `git diff df56194ed be93d0e44` shows no change to Dockerfile, .dockerignore,
  package.json or .github/. The install script's only changed lines in that range are `#` comments. The build in
  evidence/docker-build.txt (install line carrying the pinned SHA, `update` passing the no-launcher assertion,
  `assembly` succeeding, `Successfully built 7a6ff704eb18`, `/health` returning `{"status":"ok"}`, uid helio,
  runtime stage unchanged) therefore still describes this HEAD's build inputs. Its load-bearing premises (the pin,
  the tarball contents, how the runner resolves the jar) I verified myself above, so I used none of my build budget.
  Two further checks come from CI. The `docker-image` job (ci.yml:969) builds this Dockerfile on the PR and is in
  `ci-complete.needs` (ci.yml:990). cd-backend.yml:46 uses the same `docker build .` context, so `scripts/` is present
  for the COPY at deploy too.
- **.dockerignore**: the new patterns exclude `.env`, `.env.*` and `*.env` at any depth, plus `scripts/concertino/`
  and `.concertino/`. `scripts/` stays in the context. docker-build.txt's context listing shows that only the two
  `.env.example` templates reach the daemon.
- **CI/npm wiring and gates (re-run by me)**: `check:precommit-ci-parity` printed OK. `check:ci-complete-needs`
  printed OK (7 needs, including docker-image). `openspec validate pin-docker-sbt-launcher --type change` printed
  valid. Prettier passes on package.json and ci.yml. Both scripts are mode 100755 in the index. The self-test step
  sits in the `frontend` job, which is a ci-complete need. File sizes are 78 and 144 lines, both well under ~400.

### Verdict: CONFIRM

### Non-blocking notes

- docker-image has `timeout-minutes: 8`. The new path's worst case is 3 x 60 s + 6 s of backoff for the tarball,
  added to a build measured at about 195 s. That still fits, with less headroom than before.
- Unchanged from round 1: coursier resolution inside `sbt update` still reaches Maven Central without the new
  bounds. design.md states this as out of scope.
- Process disclosure: while preparing the mutants, I mistakenly copied m1-m4.sh into the worktree's parent directory
  (.claude/worktrees/task/docker-sbt-launcher-download/). I confirmed with `cmp` that they matched my scratch copies
  and removed them by literal path. The worktree itself was not touched. I started no containers or images.
