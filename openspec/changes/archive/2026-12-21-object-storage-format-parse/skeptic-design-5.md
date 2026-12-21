## Skeptic Report — design gate (round 5, skeptic-design-5.md)

Reviewed HEAD a7ba9e3e5c4b786e6d56dd9499bad7db9edaab4f (planning artifacts untracked in the change dir). The child-JVM
choice is the owner's and is not reopened. No parquet-mr allocation site is raised as a finding: isolation answers
that class. The three findings below are about the isolation wrapper itself. Each has a small text-level fix.

Probe outputs: `/home/matt/Development/helio/.concertino/scratch/HEL-578/skeptic5/`.

### What I verified (with evidence)

- **Owner ruling**: `events.jsonl` line 19, `isolate-parquet-in-child-jvm`, `answer_source: human`. C3 restates it.
- **Heap exhaustion is contained**: I re-ran the probe class in `eclipse-temurin:21-jre-alpine` (`-m 3g --cpus 1`, D6
  flags) on new 200 MiB-string files. Both snappy and zstd exit 3. `new Object[Integer.MAX_VALUE]` also exits 3, so a
  forged list count is covered by the flag.
- **Two cases are not covered by the flag or by the temp-dir cleanup**: see CR2 and CR3.
- **Class path**: tested in the real backend build and in a minimal sbt 2.0.9 project. D6's claim is false for tests.
  See CR1.
- **Arithmetic**:
  - D7: 82 x 1,500,000 + 17/4 x 41,943,040 + 15,728,640 + 41,943,040 = 358,929,600 < 402,653,184. Correct, and it uses
    `estimateParseBytes`'s factors (`SourceReadLimits.scala`).
  - D6a: 256+64+96+32+128+64 = 640; 3,072-1,536-640 = 896 MiB, against 512 today. Correct.
  - The zstd window is one at a time: `CodecFactory.HeapBytesDecompressor` drains and closes the zstd stream per page.
- **Gate contract**: `LargeReadGate.withPermit` takes a permit only when `limit > systemDefault`, and has one permit
  (`LargeReadPermits = 1`). D11 and the "would deadlock" reasoning are correct.
- **Output handling**: `JsonValueScan` is iterative with O(1) extra memory, so running it on child output is safe.
- **Prod launch path**: `ENTRYPOINT` is `-jar helio-backend.jar` with `WORKDIR /app`, so the inherited relative class
  path resolves. Cloud Run allows 3 GiB with 1 CPU (`docs/deployment.md` says up to 4 GiB).
- **Deploy files**: the functional sites of 2Gi / 75.0 / 50.0 are `cd-backend.yml:105`, `infra/deploy-backend.sh:130`,
  the `Dockerfile`, `check-cloud-run-cpu.mjs` and its self-test, and `ContainerJvmFlagsSpec`. All are in task 4.2. The
  remaining sites are comments and docs (see notes).
- **Spec deltas**: `openspec validate --strict` passes, and the MODIFIED blocks keep every existing scenario.
- **Residuals**: "not an OS sandbox, same user" is stated honestly.

### Verdict: REFUTE

### Change Requests

1. **D6 "Launch" rests on a false fact: forked test JVMs do NOT carry a real `java.class.path`.**
   - Evidence, from a throwaway spec in the real backend at a7ba9e3e5 (`skeptic5/helio-cp.txt:275-279`):
     - `java.class.path` holds exactly 3 entries: sbt's `worker-2.0.9.jar`, `test-interface-1.0.jar` and
       `shaded-gson-2.13.1.jar`.
     - The test classes come from a `java.net.URLClassLoader`.
     - A child started with `-cp <java.class.path>` fails with `ClassNotFoundException:
       org.apache.parquet.hadoop.ParquetFileReader`.
   - `sbt run` does carry the real path (`skeptic5/sbt.txt`), so only that half of the claim is right.
   - Consequence: as designed, no test of `ParquetChildProcess`, the hostile files, the envelope's child case, or any
     Parquet happy path can start a child. Worse, a hostile or crash test that only asserts "a curated `Left`, and the
     parent is alive" would pass against a child that never loaded its main class (exit 1 -> "could not be read").
   - Required:
     - Correct the claim, and make the class path an explicit launcher input. Prod's default stays `java.class.path`.
       Tests pass the test class loader's URLs. I confirmed this works on sbt 2.0.9: `getURLs` joined as `-cp` gives
       child exit 0 (`skeptic5/sbt2.txt`).
     - Say how the default is proved. Tests no longer cover it, so 4.3 and 5.2 must go through
       `ParquetChildProcess`'s own default in the built image, not through a hand-written `java -cp` command.
     - Require each hostile test to assert the specific message or exit code of its cause, not just any `Left`.

2. **A crashing child leaves files behind in the server's directory, against the spec's "SHALL leave no process or
   temporary file behind".**
   - Evidence: in the Alpine image, with D6's flags and a tmpdir set, a SIGSEGV in the child exits 134 and leaves
     `hs_err_pid8.log` (38,754 B) in the **working directory**, not in `java.io.tmpdir`.
   - The JVM also announces a core dump, with `/work/core.8` as its fallback location. `ulimit -c` in the container is
     `unlimited`.
   - D6 inherits the cwd, which in prod is `/app`, and the Dockerfile makes `/app` writable by `helio`. D6 itself notes
     that Cloud Run's disk is memory. So every crash permanently uses the instance's memory. A core file could be
     hundreds of MB, which D6a's 896 MiB does not account for. (I did not observe a core file here: this host pipes
     cores to systemd-coredump.)
   - The child runs native snappy and zstd code on hostile input, so a native crash is the case isolation exists for.
     A test-only main that calls `halt` would not reveal this.
   - Required:
     - Add `-XX:ErrorFile=<the per-run temp dir>/...` and `-XX:-CreateCoredumpOnCrash`. I verified both together: the
       working directory stays empty and the log lands in the temp dir, which `finally` deletes. (The exit code becomes
       1, which still maps to "could not be read".)
     - Make the crash test a real JVM crash (for example `Unsafe.putAddress(0, ...)`), asserting that neither the
       working directory nor the temp dir gains a file. Add a 5.4 mutation for the flags.

3. **Off-heap exhaustion is not caught by `ExitOnOutOfMemoryError`, so an over-limit snappy file is reported as "not a
   valid Parquet file".**
   - Evidence: valid pyarrow snappy files holding one 70 MiB or 100 MiB string (3.4 MB and 4.9 MB on disk) end in
     `OutOfMemoryError: Cannot reserve 73400330 bytes of direct buffer memory (... limit: 67108864)` at
     `NonBlockedDecompressor.java:67`. Exit code is 1 in the probe, stable over two runs each.
   - The JDK's Java code throws this error, not the VM, so the flag does not fire. D6 maps "3 out of memory (the JVM
     flag)" to the limits message, and "11 any other `Throwable`" to "not a valid Parquet file".
   - Consequence: snappy is the default codec, and the user is told a valid file is corrupt. This contradicts the spec
     scenario "A file that exhausts memory ... in a value, a page ... THEN the result is the limits error".
   - Required:
     - The child maps any `OutOfMemoryError` it catches, including as a cause, to the out-of-memory exit code.
     - Add a snappy fixture whose page exceeds the direct limit but fits the heap (about 70 MiB), and a mutation. The
       planned 400 MiB string hits the heap first and would not show this.

### Non-blocking notes

- **JVM text on stdout.** HotSpot writes its own warnings to stdout by default. One line would corrupt the JSON of an
  honest file. `-XX:+DisplayVMOutputToStderr` and `-Xlog:disable` would remove the risk. Redirecting `System.out` does
  not.
- **Stale statements that 4.2's "stale 2 GiB/75% comments" should name**:
  - `.claude/skills/helio-env-vars/SKILL.md:55`
  - `openspec/specs/source-read-limits/spec.md:162` ("384 MB for the 2 GiB container"). This is living spec text in a
    requirement the delta does not touch, so it needs its own MODIFIED block or it becomes false.
  - `RunLimits.scala:19`, `SourceReadLimits.scala:33`, `DraftPreviewConfig.scala:23-24`, `DraftPreviewHeapSpec.scala:53`
  - `docs/deployment.md:301-309`
- **Residual wording.** Clearing the environment stops inheritance. A same-uid child with code execution could still
  read the parent's environment through `/proc`. "Same user" implies it; one explicit sentence would be more honest
  than "no secret reaches the child".
- **Interruption.** A blocking read on a process pipe does not respond to `Thread.interrupt`. "Interrupting the caller
  kills the child", and the timeout, need stdout drained on a thread other than the waiting caller. Give both a test.
- **Request timeout.** `LargeReadGate` may wait 30 s before `parse` starts, which is already over Pekko's 20 s. The
  existing REST path has the same property, but D11 should not suggest that 15 s is the caller's whole wait.
- **Probe input.** `longlist.parquet` in the orchestrator's evidence is 17.9 MB, over the 15 MiB byte cap, so it could
  never reach the child. Size the committed fixtures under the cap.
- **Timestamps.** D6 maps every TIMESTAMP to ISO-8601 UTC. Parquet's `isAdjustedToUTC=false` values are local times, so
  a `Z` suffix asserts a zone the file does not have.
