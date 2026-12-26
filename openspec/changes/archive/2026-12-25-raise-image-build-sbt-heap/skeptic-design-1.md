## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD ca0b532479c1ac0ace6ec66d132fec6335edfc0f, artifacts untracked in the worktree.

### What I verified (with evidence)
- **Root cause.** `ci-1590-docker.txt`: `#21 104.6 [error] java.lang.OutOfMemoryError: Java heap space`, with sbt's own lines showing `max 1.00GB` and GC at 53.6% to 97.8%. `measure/default.txt` reproduces it locally with `Heap Max Capacity: 1G` in the GC log. No heap is set in `Dockerfile`, `backend/.sbtopts` or `scripts/docker-sbt-update.sh`.
- **Measurement table.** The walls, exit codes, pause totals and peaks in design.md match `measure/summary.txt` and `gc-summary.txt`; the evidence copy of gc-summary is identical. `Heap Max Capacity` in each raw log equals the requested value (1536M, 2G, 3G, 4G, 8G). The 2.7 GB figure in Risks is the 8g run's peak before a pause (2,662 MB).
- **The setting takes effect.** I ran `SBT_OPTS="-Xms1024m -Xmx4g -Xss4M -Xlog:gc+init:stdout" sbt --server -batch -d ...` in `hel2278-pre:local`. The runner's executed command line contained all four flags and no added memory flags, and the JVM printed `Heap Max Capacity: 4G` and `Heap Initial Capacity: 1G`. The `-J-Xmx` problem of HEL-1273 concerns the thin client; this path uses `--server`.
- **Decision 2.** `/opt/sbt/bin/sbt` lines 291-346: the defaults are Xms/Xmx/Xss4M/ReservedCodeCacheSize (128m at 1 GB), and any -Xmx in the options stops all of them. The claim is correct.
- **The check's signal.** `were spent in GC` is present in both recent main logs and in the failed log, and absent in all five passing local runs, 1536m included.
- **CD.** `cd-backend.yml` runs on ubuntu-latest with a plain `docker build`; the setting is in the script, so it needs no build argument.
- **Timing claims.** `#21 DONE 168.2s` and `#21 DONE 195.5s` in the two main logs match Decision 6.
- **Runtime stage.** It copies only the jar from the builder, so SBT_OPTS inside a RUN script cannot reach its config. Task 3.3 proves it.
- **Artifacts.** `openspec validate --strict` passes. Every AC maps to a task: AC1 to 2.1/3.2, AC2 to 3.3, AC3 to 3.2 plus the docker-image job, AC4 to 2.2/2.3. No scope drift, no placeholders.

### Stated selection criterion
"The compile needs about 1.4 to 1.9 GB, so 4 GB leaves about twice that, and is a quarter of the runner's 16 GB. One place covers `update` and `assembly`, and needs no build argument, so `cd-backend.yml`'s plain `docker build` gets it."

### Verdict: CONFIRM

### Non-blocking notes
1. **Capture stderr (do this in task 2.3).** The CI runner uses BuildKit, which writes its progress, including RUN output, to stderr. The step must be `docker build ... 2>&1 | tee <file>`; a plain `| tee` saves almost nothing and the check would go red. The local legacy builder writes to stdout, so the local proof cannot show this mistake. Let the selftest's wiring case require `2>&1` as well as pipefail and tee.
2. BuildKit prefixes each line (`#21 65.08 ...`), so the check's patterns must not be anchored to the line start. Include a fixture with that prefix for the `Heap Max Capacity` line too.
3. Task 3.2 runs the check on the failed job's log. That log has no `Heap Max Capacity` line, so it fails under (a) whatever (b) does. Show that the output also names the GC warning, or rely on the selftest case that has two good 4G lines plus the real warning.
4. Decision 4 derives the expected value from the script, where it is written `4g` and the JVM prints `4G`. The JVM prints values that are not whole gigabytes in M (1536m gives 1536M). Upper-casing is enough; if no value can be extracted, the check must fail.
5. Save the log under `$RUNNER_TEMP`, outside the build context.
6. After the first green docker-image run, put its assembly time in the ci.yml comment: 168 s and 195 s were measured under the old heap and sit against a 180 s allowance.
