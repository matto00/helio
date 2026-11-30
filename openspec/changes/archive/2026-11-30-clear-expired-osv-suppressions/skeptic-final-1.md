## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 812ceab4a172b884f154e81595dffe478fddd689 against live-resolved base 014317f538d3ec10f0394407f2c36d7e8e4fb7d4
(`resolve-review-base.sh`, exit 0). Scratch output: `/home/matt/Development/helio/.concertino/scratch/HEL-1893/skeptic-final/`.

### What I verified (with evidence)

- **Diff scope.** `git diff BASE...HEAD` touches `backend/build.sbt` (4 dependencyOverrides lines plus comments, inside the
  existing `dependencyOverrides` Seq), `backend/osv-scanner.toml` (3 `[[IgnoredVulns]]` removed, header rewritten), the new
  `TransitiveJarLinkageSpec.scala`, and the change dir. No unrelated edits.
- **aircompressor 2.0.3 is a drop-in for 0.27 (the HEL-452 reason was wrong).** I ran `javap -protected` over every class of
  both jars myself: 124 classes each, identical class lists, and the API dumps are identical (959 lines each, `diff` empty).
  Both are Java 8 bytecode (major 52). There is no native or multi-release payload. The 2.0.3 POM has no compile-scope
  dependencies. Consumers on the classpath are orc-core 1.9.8 and parquet-hadoop 1.13.1 (LZ4_RAW). Identical binary API
  covers both.
- **ZooKeeper 3.8.6 transitive impact.** The 3.8.6 POM adds compile deps logback-core/classic and commons-io. I exported
  `Compile/dependencyClasspath` fresh: 255 jars, byte-identical to the executor's `cp-after.txt`. Compared with
  `cp-before.txt`, only aircompressor, zookeeper and zookeeper-jute change. logback stays 1.5.38, commons-io 2.16.1,
  netty 4.1.137.Final. No module is added and nothing is downgraded.
- **AC "unsuppressed scan on the current SBOM; list matches the scan".** I regenerated the SBOM (`sbt generateSbom`, fresh,
  252 components; exactly one each of `aircompressor@2.0.3`, `zookeeper@3.8.6`, `zookeeper-jute@3.8.6`) and scanned it with
  osv-scanner 2.5.1 (the CI version; binary sha256 f9f25499…94be). With an empty config: exit 0, `results: []`. With the
  committed `osv-scanner.toml` (the CI invocation): exit 0, `results: []`. To check that the scanner was live and could
  find advisories, I scanned the executor's pre-change SBOM with the same binary and an empty config: exit 1, aircompressor
  0.27 GHSA-vx9q-rhv9-3jvg and zookeeper 3.6.3 GHSA-7286-pgfv-vxvh plus GHSA-r978-9m6m-6gm6. The two SBOMs differ only in
  those 3 purls. The suppression set (none) equals the unsuppressed scan's set (none).
- **Point (a), the back-dated red.** I reproduced it without back-dating: base `osv-scanner.toml` plus the pre-change SBOM
  gives `TZ=UTC` exit 1 (1 result) and `TZ=America/Los_Angeles` exit 0 (0 results). So the committed config really fails
  in CI's time zone. The red is real. The evidence file's explanation of why the local run passed is inaccurate (see the
  notes).
- **AC "fixed version exists → upgrade and remove".** Both fixes are achievable with no Spark bump and no API change (see
  above). All three suppressions are removed. The "keep, say why, 90 days" branch does not apply.
- **AC "re-verify ZooKeeper reachability".** I re-ran `git grep -i 'SPARK_MASTER|recoveryMode|zookeeper|curator'` over
  `backend/src/main`, `infra`, `.github` and `Dockerfile`. The only hits are `application.conf:146-148` (`masterUrl =
  "local[*]"`, overridable by `SPARK_MASTER_URL`). Nothing sets that variable or `spark.deploy.recoveryMode`, so prod runs
  local mode and the HA path is unreachable. This now matters only as context, because the jars are upgraded anyway.
- **Linkage spec.** I ran `testOnly com.helio.spark.TransitiveJarLinkageSpec` fresh: 4 succeeded, 0 failed. The ZooKeeper
  client log shows a real 3.8.6 client connecting to the closed port and closing. Point (b): the two functional tests are
  guards against a LinkageError and are not red-first. The red-proven part is the version assertions: (0,27,0) < (2,0,3)
  and (3,6,3) < (3,8,6). The executor's red and mutation output matches that logic. I accept this. The functional tests
  are honestly labelled as linkage checks and are not claimed as reds.
- **Point (c), full backend suite.** I read all 4 shard logs: 800 suites (200/199/200/201), 0 aborted, 0 failed (2600 +
  2200 + 2508 + 3252 succeeded; 5 canceled, which are the assume-gated suites). Each shard ends with `[success]`. Shard 2
  contains the new spec passing its ">= 3.8.6" and ">= 2.0.3" assertions, which proves the shards ran with the overrides.
  The executor's `build.sbt.good` snapshot equals `git show HEAD:backend/build.sbt` (diff empty). The shards finished at
  17:17 and the commit is 17:19. That ordering is only mtime and commit-time evidence, so it is not self-authenticating.
  The in-log version assertions plus the identical build.sbt are the actual corroboration.
- **AC "security job passes in CI".** No PR exists yet (`gh pr list --head <branch>` is empty), so CI has not run. I ran
  CI's exact local equivalent above (generateSbom, non-zero component control, scan with the committed config, and the
  empty result, which clears the jq CVSS filter trivially). It passes. The real CI run happens at delivery.

### Verdict: CONFIRM

### Non-blocking notes

- `evidence/red-scan-before.txt` section (b) attributes the local exit 0 to osv-scanner "still honouring at 00:42 UTC".
  The real cause is that osv-scanner evaluates `ignoreUntil` in the local time zone (PST here). I reproduced this:
  `TZ=UTC` gives exit 1. Worth correcting so the evidence does not imply a scanner quirk.
- The CI `security` job is still unobserved. The orchestrator should confirm it is green on the PR before merge.
- `TransitiveJarLinkageSpec.scala:79` could compare with `classOf[ZooKeeper].getName` instead of a string literal (cosmetic).
