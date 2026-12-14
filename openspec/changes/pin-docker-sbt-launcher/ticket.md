# HEL-2138: CI docker-image: sbt launcher jar download intermittently fails its checksum

## Description

The main CI `docker-image` job sometimes fails in the Dockerfile's `cd backend && sbt update` step with:

```
shasum: standard input: no properly formatted SHA checksum lines found
failed to download launcher jar: https://repo1.maven.org/maven2/org/scala-sbt/sbt-launch/2.1.2/sbt-launch-2.1.2.jar (shasum mismatch)
```

It happened twice on 2026-12-13, after the merges of HEL-2118 (00f2dfed6) and HEL-2063 (807db0274, job 151383789165). The driver logs record it on earlier days too: 2026-11-30, 2026-12-04 and 2026-12-09. A rerun has always passed, but each one costs about 30 minutes and holds the green check. The checksum file seems to come back empty or not as a checksum, so the sbt runner script cannot verify the jar it downloaded.

## Acceptance criteria

* The root cause is confirmed with a probe, for example by fetching the jar and its `.sha1` the way the script does, before anything is changed.
* The docker build gets the sbt launcher reliably: for example the jar comes from a cache or a pinned, checksummed download that retries, and a failure names its cause.
* Nothing is downloaded without verification; the checksum check is kept or replaced by an equivalent.
* The image still builds and runs the backend as before.

## Agent notes

The same message appeared in the CI log of `00f2dfed6` (run 49180666538) and in `807db0274` (run 49208930465, job 151383789165). Look at how `sbt` is installed in the Dockerfile and how the other CI jobs (ci-sbt) get it, which do not fail this way.

Premise validation (orchestrator, Setup): the attempt-1 log of job 151383789165 shows `entering thin client - BEEP WHIRR`, `starting sbt server in the background`, then exactly 300 s later `sbt server did not start within 300 seconds` and `cat: /root/.cache/sbt/boot/sbt-launch/2.1.2/sbt-launch-2.1.2.jar.sha1: No such file or directory` before the shasum message. The .sha1 file was never written; the observed failure follows a 300 s stall of the background server's launcher download/boot. The probe must establish why. Evidence: .concertino/runs/HEL-2138/evidence/premise-validation.md.

## Driver constraints (binding)

See the driver brief restated in tasks.md `## Standing Constraints` (C1-C14 and the rest): no .env reads, quoted heredocs, exact PIDs, nice -n 19 docker builds (a few at most, count them), red committed before the fix, scratch only in the main checkout's .concertino/scratch/HEL-2138/, no images pushed, built images/containers removed by exact id.
