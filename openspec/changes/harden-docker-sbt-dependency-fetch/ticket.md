# HEL-2142: CI docker-image: sbt's own dependency fetch fails on a Maven Central 429

## Description

HEL-2138 installs the sbt launcher from a pinned, checksummed tarball. The next step, `sbt --server -batch update` in
the Dockerfile, still has the launcher fetch `org.scala-sbt:sbt:2.0.9` from Maven Central. That fetch has no retry,
and it failed on 2026-12-14:

- main run 49267966845 (dabd60aa3), job 151578548534: `HTTP response code: 429 for URL:
  https://repo1.maven.org/maven2/org/scala-sbt/sbt/2.0.9/sbt-2.0.9.pom`, then `could not retrieve sbt 2.0.9`;
- HEL-2039's PR CI (#1490), job 151725933303: the same `could not retrieve sbt 2.0.9`;
- HEL-2125's PR CI (#1497), job 151939884732: `ResolutionError$CantDownloadModule: Error downloading
  org.scala-sbt:sbt:2.0.9` (driver-reported third occurrence, confirmed by the orchestrator).

All three fail at Dockerfile step `[builder 9/11] RUN cd backend && sbt --server -batch update`. Each failure cost a
rerun.

HEL-2138's lane also listed these follow-ups, folded in here:

1. The Coursier downloads in `sbt update` have no time bound.
2. The retry backoff delay is untested.
3. Worst-case headroom is about 186 s plus about 195 s against the job's 8-minute limit.
4. Booting the image locally needs placeholder `GOOGLE_*` values and `--add-host`. That is worth a short dev note.

## Acceptance criteria

- A 429 or a transient network error while sbt fetches its own dependencies no longer fails the docker-image job.
  Choose the cause-level fix: for example, pre-fetch the sbt boot dependencies in the pinned-tarball step, or retry
  with bounded backoff. Prove it by simulating a 429 for that step.
- Every download in the image build has a time bound, and the worst case fits inside the job timeout with stated
  headroom.
- The backoff path is tested.
- The dev docs say how to boot the image locally.

## Agent notes

Do not go back to an unpinned download. HEL-2138's checksum guarantee must hold. The archived change is
`openspec/changes/archive/2026-12-13-pin-docker-sbt-launcher` (HEL-2138, f19c0e8d6).
