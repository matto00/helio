## Context

Two JVMs matter and have different caps. The **sbt JVM** loads the build and runs the compiler in-process. The **forked test JVM**
(and the forked `sbt run` server) already has `-Xmx3g` from `backend/project/LocalJvmHeap.scala`. This change is about the first.

Three runners start sbt, and they treat option files differently (read from their source, then measured):

| Runner | Where | Options it adds itself | `SBT_OPTS` with a `.sbtopts` |
| --- | --- | --- | --- |
| sbt-extras | the desktop | `-Xms512m -Xss2m`, no `-Xmx` | ignored |
| official 2.1.3 (`setup-sbt@v1`); 1.10.7 (`docs/cloud-dev-setup.md`) | CI; cloud sessions | `-Xms1024m -Xmx1024m -Xss4M`, unless it sees `-Xmx`, `-Xms`, `-Xss` or `-XX:MaxRAM*` | used |
| official 2.0.9 | image build | the same; `docker-sbt-update.sh` passes `-Xmx4g` in `SBT_OPTS` | used |

## Goals / Non-Goals

**Goals:** a cap in the repo for a plain `sbt`; `-J-Xmx` and `JAVA_TOOL_OPTIONS` still win; CI and image build unchanged; the webhook spec
accepts a closed connection for exactly the three cases the owner named and proves as much as before.
**Non-Goals:** see proposal.md.

## Decisions

**D1. The cap is a JVM flags file named in `.sbtopts`.** `backend/.sbtopts` gets the line `-J-XX:Flags=.sbt-heap.flags`; the new file
holds a comment and `MaxHeapSize=6g`. The JVM reads a `-XX:Flags` file before `JAVA_TOOL_OPTIONS` and the command line, so any `-Xmx`,
wherever it comes from, wins. Alternatives, each rejected by the matrix or the runner's source:
- `-J-Xmx6g` in `.sbtopts`: sbt-extras puts file options after the command line's, so `sbt -J-Xmx3g` and `JAVA_TOOL_OPTIONS` would lose.
- a tracked `.jvmopts`: it loses to `-J-Xmx` but beats `JAVA_TOOL_OPTIONS`, which lanes use for `run-gate.sh`; CI writes that file itself.
- `-XX:MaxRAM=24g` or `MaxRAMPercentage`: the official runner sees `MaxRAM` and drops its own 1 GB default, so the CI `security` job would
  change.
- a cap in `build.sbt`: it can't size the JVM it is loaded in.

**D2. The value is 6 GB** (`evidence/compile-measurements.txt`). A clean compile of every main and test source used at most 5.4 GB of heap
at 6 GB, with no full collection (133 s). At 4 GB it finished in 136 s, but filled the whole heap and needed 2 full collections. At 3 GB it
needed 35 full collections, spent 30.5 s of 181 s in pauses (up to 92 % of one 10-second window) and was not finished when the desktop app
restarted and ended it. HEL-604 saw the same compile run out of memory at 3 GB in CI. 5 GB was not measured. The reason for 6: the compile
uses about 5.4 GB when it can, 4 GB leaves nothing to grow into, and CI's `backend-compile` job has 6 GB for the same work.
*Full suite:* measured in the one full suite this ticket runs anyway, with the plain cap in force (task 3.4). The executor writes the
sbt JVM's peak into this paragraph: **at most 593 MB of heap used (258 MB left after a collection), 1,034 MB resident at its peak**
(`evidence/full-suite-memory.txt`: 17,126 tests passed; the compile came from sbt's disk cache, so it is not in these numbers). The forked test
JVMs, at 2 GB each, one at a time, reached 2.3 GB resident. The tests run in the forked JVM, so the sbt
JVM is expected to need less than the compile. If its heap after a collection goes above 5 GB, that is an escalation, not a silent change.

**D3. CI and the image build keep their values.** `evidence/heap-matrix-before.txt` and `heap-matrix-prototype.txt` run the real runners
(sbt-extras, and the official 1.10.7, 2.0.9 and 2.1.3; 2.0.9 matches the checksum pinned in `docker-install-sbt.sh`) with a stand-in `java` that prints the JVM's final heap flags for the exact
options given. Every CI and image-build row is the same before and after: security 1 GB, backend-compile 6 GB, legs 3 GB, e2e 2 GB, image
4 GB. The image's `update` step runs before `backend/` is copied, so it has no `.sbtopts`; `assembly` has both files. The executor repeats
the matrix on the committed files. In the whole matrix only two rows change, both on the desktop's runner without a working option.
With an official runner a developer gets that runner's own 1 GB, before and after: the repository's value is the desktop runner's cap, and
the official one is already lower. `SBT_OPTS=-Xmx3g` works there; `SBT_OPTS=-J-Xmx3g`, the form documented today, stops its JVM
(`Unrecognized option`).

**D4. One permanent test, `SbtHeapCapSpec` (backend).** It reads the `-J` options from `backend/.sbtopts` and starts `java <options>
-XX:+PrintFlagsFinal -version` in `backend/` three times: no override gives 6 GB, `-Xmx3g` gives 3 GB, `JAVA_TOOL_OPTIONS=-Xmx5g` gives
5 GB. It also asserts that `.sbtopts` holds no `-Xmx` and no `MaxRAM`, because the official runner would react to them. A missing flags file
stops the JVM, and the test. It takes about a second. No cheaper test sees this: the fault is the JVM's precedence order. It can come back
silently: nothing else fails when the cap is lost. In the test the child's environment has `JAVA_TOOL_OPTIONS`, `JDK_JAVA_OPTIONS` and
`_JAVA_OPTIONS` removed first, so a lane's own setting does not change the result.

**D5. The webhook spec.** Cause (HEL-2326, `evidence/d6-probe.txt` in its archived change): the server binds with TCP half-close off, so when
the client's side ends, the framing breaks, or a chunked body is too long, before the answer is ready, it closes the connection with
nothing sent. How long the answer takes is the database.
- **A fourth case has the same fault and stays strict.** "5,000 chunked bytes" is a complete, well-framed request that is too long. The design
  review's lock-held probe, and HEL-2326's, got a reset with zero bytes for it too: an over-long chunked body is enough, no half-close or broken
  framing is needed. The owner's yes does not cover it, so its expectation does not change here, and it can still fail on a slow database.
  The question is parked for the owner; `ticket.md` and the PR text say so. The spec's comment names it.
- `onSocket` collects what arrives. For the three named cases only, "closed" means: end of stream or a connection reset, with **zero** bytes
  received. A timeout is not a close. If any byte arrived, it is judged as an answer: it must be the full 400 with the refusal text and
  `no-store`, also when a reset follows it. The other cases keep the present strict reading, in which a reset is a failure.
- The server may still be working when the client sees the close, so "nothing stored" checked at once could be true too early. The spec binds
  the routes in a thin wrapper that keeps each request's `Future[RouteResult]`; both captures stay open until that future is done, and only then
  the rows are counted. This applies to every case, a closed one included, and it also fails if the route was never reached (then the case
  would prove nothing).
- In a closed case the route's own response is judged exactly like a received one: `Complete` with status 400, the refusal text,
  `no-store`, and the marker in no header and not in the body. The review's probe saw exactly that response in all three cases, twice. A
  rejection or a failed future is a failure of the test.
- One added test for each of the three named cases holds `LOCK TABLE data_sources IN ACCESS EXCLUSIVE MODE` from before the request until the client has its outcome,
  or at most 1.5 s, and then runs the same checks. It also asserts that the route's result was not done before the lock was released, so the
  lock can't stop working unnoticed; it does not demand a close. This is the slow database, made certain. It replaces luck: without it the new branch
  would hardly ever run.
- The shared `refused` helper stays the only place for the checks, so the tolerated cases can't check less than the others.
- The limit, stated in the spec's comment: a line logged after the route's result is done is not seen.

**D6. Documentation.** `CLAUDE.md`: the owner allowed only the lines about sbt's cap, so exactly one line changes, the table row below. Its
cells keep the column widths, so Prettier leaves the other rows alone.

Old:
```
| sbt server JVM heap                | **not capped by the repo** (16 GB default); pass `-J-Xmx3g` / `SBT_OPTS=-J-Xmx3g` | `-Xmx3g`                                | n/a                                                                                              |
```
New:
```
| sbt server JVM heap                | 6g from `backend/.sbt-heap.flags` (the official sbt runner sets its own 1g first) | 1g to 6g by job (see `CONTRIBUTING.md`) | `sbt -J-Xmx8g testFull` (`SBT_OPTS` is ignored or not, by runner: see `CONTRIBUTING.md`)         |
```
`CONTRIBUTING.md` ("Local resource caps"): the sbt row, the paragraph below the table that says no tracked file may carry the cap, and the
"apply only when `CI` is unset" sentence (this one cap has no such test; CI's own values win). The CI cell lists every job: `security` 1 GB (the runner's default),
`backend-compile` 6 GB, legs 3 GB, e2e 2 GB, image build 4 GB. It says: `sbt -J-Xmx<size>` works with every runner, and
`JAVA_TOOL_OPTIONS=-Xmx<size>` for a fixed command; sbt-extras ignores `SBT_OPTS` in `backend/`; the official runner uses it, but only as
`SBT_OPTS=-Xmx3g`, because `-J-Xmx3g` there stops the JVM; the official runner applies its own 1 GB when it finds no setting;
`MaxRAMPercentage` does not override the file. With the official runner a plain `sbt` leaves a server running that keeps the heap it started
with, so an override needs `sbt shutdown` first, or `--server`.
`MISTAKES.md`: the two bullets that call the sbt JVM uncapped are corrected, and the trap is added: the same `SBT_OPTS`
value is silently ignored by one runner and fatal in the other; check with `sbt "eval java.lang.Runtime.getRuntime.maxMemory"`.

## Risks / Trade-offs

- `-XX:Flags` takes a path relative to the current folder, and a missing file stops the JVM. `.sbtopts` is itself only found in the current
  folder, both files are tracked, and the failure is loud and names the file. An IDE that reads `.sbtopts` starts sbt in `backend/` too.
- Heap is not all memory: at 6 GB the process reached 7.1 GB resident. The documentation says so.
- Three lanes compiling at once can still reach about 21 GB, plus their test JVMs; that fits 62 GB, where three times 16 GB did not.

## Planner Notes

- Self-approved: the file name, the 6 GB value, one permanent test, the lock-based slow database, the route-result wrapper.
- After review round 1: the fourth-case question is for the owner; runner-specific wording; D5 demands the exact route response.
- No spec requirement changes for the webhook endpoint: the product does not change.
- `.github/workflows/ci.yml` says in a comment that `.sbtopts` is "untouched" (by the HEL-1273 step). It stays: editing it would add suites
  for a comment.
- No migration, no frontend, no browser test.
