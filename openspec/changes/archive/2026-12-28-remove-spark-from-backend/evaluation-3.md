## Evaluation Report — EVAL_CYCLES=0 (evaluation-3.md)

Reviewed: d36e7bb1502562f1fc88ef2caa119c46ed18d9c3 (9d89233ab fix, 7e2432ff4 guard, d36e7bb15 evidence). Base, resolved live: 43f1d4a9e.

**Correction to my earlier reports.** `evaluation-1.md` said the parboiled references to `scala-reflect` were "compile-time code", and `evaluation-2.md` repeated that scan and passed it. That was wrong. I judged by package name and never loaded the classes. This time I loaded and verified every class, and listed what is left class by class.

### Phase 1: Spec Review — PASS

Issues: none.

- The live spec names `scala-reflect`, adds a scenario for linking on the server's class path, and names all three codecs CI reads. 642 of 642 live specs validate strictly.
- Counts: my own SBOM comparison matches `libraries-shipped-after.txt`, 137 libraries. osv-scanner reports no issues over the 137. The totals in `jar-specs.txt` add up to 754 suites, 7,493 passed, 9 canceled, as stated.

### Phase 2: Code Review — PASS

**Is there a second library of this kind? No.** My own tools, on the base jar and the final jar:

1. **Loading.** I linked (which verifies) all 79,706 classes of the final jar with only the JDK above it, and all 117,801 of the base jar. 24 classes link in the base jar and not in the final one, the same 24 as in `linkage.txt`. All are optional adapters: logback XZ, Hikari's codahale and javassist classes, shaded netty's LZF and log4j, commons-logging's log4j and servlet, Hadoop's log4j appenders, Flyway's log4j2. No class of ours, Slick, Pekko, parboiled or spray fails.
2. **What linking cannot see.** I listed every remaining mention of a removed class in the final jar: in code, in descriptors and annotations, in string constants, and in service and configuration files. No service or configuration file names one. The code mentions outside those adapters are in Hikari's metric setter, netty's logger choice and annotations, Hadoop's `StringUtils`, `LogLevel`, `TaskLog` and shaded Jersey, and Flyway's `ConfigUtils` and log4j2 creator. They match the table in `libraries.md`. I read the Flyway one in byte code: the missing class is used only by `getPossibleFlywayConfigurations`.
3. **The crash.** I repeated the failing request on the final jar: `GET /api/pipelines/:id/outputs` answers 200 and the server keeps running. The jar in `helio-hel2309:after` is the same file.

The limit: a class name built at run time is invisible to all of this, and live cloud providers were not called.

**The 36 test-only libraries and six reviewed exceptions.** The reasons hold. The four classes outside the YAML log format are in my list too, with the same explanation; the YAML pair needs a log format that `logback.xml` does not configure.

**The guard.**
- **It can fail.** Besides the executor's red run, I used a different fault: `janino` moved to test scope for one sbt session, no file changed. The first case failed and named `EnvUtil` and `janino`. Unchanged, both cases pass.
- **It is cheap.** About 10 s, once per suite run, in one shard.
- **It works on a handed-over build.** I packed `backend/target/out` as the CI script does, unpacked it in a second worktree at another path, and ran `compile; testOnly` with CI's 3 GB heap. The log check says 0 sources compiled, and both cases pass. The compile cache was the machine's shared one, so this is close to a CI leg, not a copy of one.
- **False alarms.** Two are possible after a normal bump, see the suggestions. Both fail loudly, name the class, and are settled by one line.

**Full suite and its one failure.** Read, not re-run: 16,840 passed, 1 failed, 27 canceled, 1,583 suites on 7e2432ff4.

The failure, `WideRowRunSameHashSpec` "control: the same run and read over ordinary values", is noise:
- It measures the CPU time of the whole test JVM, so garbage collection and threads left by other suites count too.
- In the same run, the ordinary-names twin cost 830 to 940 ms while the crowded case it is compared with cost 270 to 300 ms. The easy input cannot really cost three times the hard one, so other work was being counted.
- The same control took 150 to 270 ms in the earlier recorded runs, and 210 ms alone on this commit.
- This change touches no code on that path. `scala-reflect` was already on the test class path, and the new spec ran 18 minutes later.

I do not want a full re-run. CI runs the whole suite again in shards; a second failure of this case there would be a finding.

**Light gates** run by me, all pass: test-rules, openspec, spec-structure, scala-quality, precommit-ci-parity, schemas, dependabot, test-temp-dir-hygiene.

**Test rules.** One new backend spec without a database or browser. No cheaper or existing test can see this fault, because every other spec runs on the larger class path. It is worth keeping: any bump can bring the fault back.

### Phase 3: UI Review — PASS (no UI change)

Start-up and the Outputs list on the final jar, as above. I read the recorded e2e leg 3 result (95 passed) and did not repeat it. Everything I started is stopped, and my extra worktree is removed.

### Overall: PASS

### Non-blocking Suggestions

- The guard also fails when a reviewed line is no longer mentioned. A bump of logback, or of the test library that brings `xz`, could then turn a Dependabot PR red with nothing wrong in production. Consider printing stale lines instead of failing.
- It counts annotation types as mentions. If a test library ever brings `org.jetbrains:annotations`, about 25 PostgreSQL driver classes would be reported, although a missing annotation class is harmless.
- `libraries.md` says its table leaves no reference out. That is true of what `jdeps` reports. The PostgreSQL driver's and Parquet's shaded hashing class's jetbrains annotations are missing from it; they are harmless.
