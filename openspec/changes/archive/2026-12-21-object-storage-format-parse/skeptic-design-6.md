## Skeptic Report — design gate (round 6, skeptic-design-6.md)

Reviewed HEAD a7ba9e3e5c4b786e6d56dd9499bad7db9edaab4f (planning artifacts untracked in the change dir). Scope: the three
round-5 defects, contradictions introduced by their fixes, and the round-5 notes that were taken up.

Probe: `/home/matt/Development/helio/.concertino/scratch/HEL-578/skeptic6/` (`src/Child.java`, `src/Parent.java`,
`run.sh`, `run.txt`, `run2.txt`). A Java parent starts the child with `ProcessBuilder`, D6's resource flags, a cleared
environment, an inherited cwd and its own relative `java.class.path`, in `eclipse-temurin:21-jre-alpine`
(`-m 3g --cpus 1`, uid 1000). The child decodes on an explicit 1 MiB thread with the D6 `Throwable` handler. The
parquet classes come from an older helio jar plus snappy-java 1.1.10.9, not this branch's jar.

### What I verified (with evidence)

**1. Class path: resolved.**
- D6 "Launch" now states the true fact (forked tests hold only sbt's three worker jars). `classPath` is a launcher input,
  specs pass their `URLClassLoader`'s URLs, and prod's default stays `java.class.path`.
- The default works on musl: the probe parent used its own relative `java.class.path` and the child loaded and decoded.
- The default is proved through `ParquetReadCheck`, which uses every default, in CI (4.3, asserting the row count) and in
  the lane (5.2). A child that cannot start prints a message, not the count, so a wrong default turns CI red.
- The extra mains in the jar are safe: `assembly / mainClass` and `Compile / run / mainClass` are both set explicitly
  (`backend/build.sbt:94-95`).
- "Every hostile test asserts its own cause (exit code and message)" is binding text in D10.

**2. Crash files: resolved.**
- With the two flags, a real SIGSEGV leaves the cwd empty and `hs_err.log` (41,311 B) in the per-run temp dir, which
  `finally` deletes. "CreateCoredumpOnCrash turned off, no core file dumped" is reported.
- Without the flags the same crash exits 134 and leaves `hs_err_pid171.log` in the cwd. The 5.4 mutation is therefore
  really red.
- D10 requires a real JVM crash and an assertion on both the cwd and the temp dir. The spec scenario says the same.

**3. OutOfMemoryError: resolved.**
- `snappy70.parquet` and `snappy100.parquet` now exit 3 (was 1), from the handler: `Cannot reserve 73400330 bytes of
  direct buffer memory`. An OOM two causes deep also exits 3. Heap OOM and `zstd200` exit 3 from the flag.
- StackOverflow still exits 11, so the handler does not blur the two.
- D10 has the 70 MiB snappy fixture; 5.4 has the caught-OOM mutation. Without the mapping the code is 11 with another
  message, so the mutation can fail. The spec scenario now says "heap or off-heap".

**Round-5 notes taken up: correct.**
- JVM text: HotSpot really does print warnings on stdout by default; with `-XX:+DisplayVMOutputToStderr -Xlog:disable`
  only the child's JSON is left (`run2.txt`). An honest 300,000-cell file still reads with the full flag set, snappy and
  zstd, at 149-160 MB peak.
- Stdout on its own thread: consistent with "Time"; interrupt and timeout each have a 5.4 mutation.
- Timestamps: D6 and the spec agree (`Z` only for UTC).
- Stale 2 GiB / 75% statements: every site I found with `git grep` is in task 4.2 or in a delta.
- The source-read-limits delta copies the requirement at line 162 with all three scenarios intact and changes only the
  budget clause. 25% of 1,536 MB is 384 MB. `openspec validate --strict` passes.
- Heap: `-m 3g` at 50.0/33.3 gives MaxHeapSize 1,610,612,736 and InitialHeapSize 1,073,741,824.
- The `/proc` residual is now stated honestly.

No new contradiction found between design, tasks and specs.

### Verdict: CONFIRM

### Non-blocking notes (for the executor)

Within the three defects:
- **A crash and a failed start share exit code 1.** With `-XX:-CreateCoredumpOnCrash` the crash exits 1, the same as
  `ClassNotFoundException`, with the same message. "Exit code and message" cannot tell them apart for this one test.
  Give it a positive sign that the child ran, for example a marker the crash main writes first, or `hs_err.log` seen in
  the temp dir before it is deleted.
- **Assert the exit code, not only the message, for the 70 MiB snappy file.** Without `MaxDirectMemorySize` the file could
  decode, exceed the 40 MiB output cap and give the same limits message. `MaxDirectMemorySize` is also not in 5.4's list,
  although D10 says every D6 bullet has a mutation.
- **`ParquetReadCheck` has no creating task.** It is in D1 and D6 and used by 4.3 and 5.2. Create it with 3.5.
- **Compiler-thread crashes write one more file.** `DumpReplayDataOnError` is true by default and writes
  `replay_pid*.log` to the cwd. I confirmed the flag and its default, not such a crash. `-XX:-DumpReplayDataOnError`
  closes it (a product flag in this image, no unlock needed).
- **Spec wording.** The memory scenario says "a Parquet object of a few KB ... heap or off-heap". The snappy fixture is
  about 3.4 MB. Say "a small Parquet object".

Outside the three defects:
- **Limits message for Parquet.** A 3.4 MB, one-row file will now get it. If it lists only the byte, row and cell caps, it
  reads as untrue. For Parquet, also mention decoded size or memory.
- **Wait time in D11.** `LargeReadGate` may wait 30 s before `parse` starts. The README should not present 15 s as the
  caller's whole wait.
- **CI step.** The image has a server `ENTRYPOINT`; the new step needs `--entrypoint java` and `-i`. The `docker-image`
  job has only 89 s of headroom, so the arithmetic update in 4.3 matters.
