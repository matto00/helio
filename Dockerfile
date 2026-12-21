# Registry prefix for Docker Hub base images. Every Docker Hub FROM must use it: CI overrides it to
# mirror.gcr.io/library (HEL-1452, avoids Docker Hub 429s); CD builds with this default.
ARG BASE_REGISTRY=docker.io/library

# Stage 1: Build fat JAR
FROM ${BASE_REGISTRY}/eclipse-temurin:21-jdk-jammy AS builder

# sbt comes from the official tarball, pinned and SHA-256-verified, with bounded retried fetches (HEL-2138). The
# tarball carries the launcher jar, so the runner never downloads one at first start (the apt runner did, unbounded
# and unverified by cause, and a failed fetch surfaced as a false "shasum mismatch" after a 300 s thin-client wait).
# The version and checksum are pinned inside the script, not here.
COPY scripts/docker-install-sbt.sh /usr/local/bin/docker-install-sbt.sh
RUN /usr/local/bin/docker-install-sbt.sh

WORKDIR /build

# Cache dependency resolution before copying full source
COPY backend/project/build.properties backend/project/
COPY backend/project/plugins.sbt backend/project/
# sbt meta-build sources: build.sbt references objects defined here, so sbt cannot load the build without them
COPY backend/project/*.scala backend/project/
COPY backend/build.sbt backend/
# Dependency resolution is bounded and retried (HEL-2142): the launcher fetches org.scala-sbt:sbt from Maven Central and a
# Central 429 failed three CI runs. The script runs `sbt --server -batch update` (--server: foreground, no thin client /
# background server with its 300 s wait, so a boot failure is in the log at once) up to 3 times, each under a wall bound
# and with download timeouts, backing off between attempts; odd attempts resolve from Maven Central then Google's Central
# mirror, even attempts from the mirror only. It also fails the build if a launcher jar was downloaded after all.
COPY scripts/docker-sbt-update.sh /usr/local/bin/docker-sbt-update.sh
COPY scripts/docker-sbt-repositories.txt scripts/docker-sbt-repositories-mirror-only.txt /usr/local/share/helio-sbt/
RUN cd backend && /usr/local/bin/docker-sbt-update.sh

# Assembly makes no network request after `update` (probed under --network none, HEL-2142 D0.5); it runs under the
# repository list the successful `update` attempt used, because coursier's cache is keyed by URL.
COPY backend/ backend/
RUN cd backend && /usr/local/bin/docker-sbt-update.sh assembly

# Stage 2: Minimal runtime image
FROM ${BASE_REGISTRY}/eclipse-temurin:21-jre-alpine AS runtime

RUN addgroup -S helio && adduser -S helio -G helio

WORKDIR /app
COPY --chown=helio:helio --from=builder /build/backend/target/scala-2.13/helio-backend.jar helio-backend.jar
RUN mkdir -p data && chown helio:helio /app /app/data

USER helio

EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=15s \
  CMD wget -qO- http://localhost:8080/health || exit 1

# HEL-578: 50% of the 3 GiB production container (`--memory=3Gi`) is the same 1,536 MB heap as 75% of 2 GiB was; the other half
# holds the JVM's own non-heap memory and the one short-lived Parquet child JVM (up to ~640 MiB). Change the container memory and
# these percentages together: `npm run check:cloud-run-cpu` checks that memory x MaxRAMPercentage stays 1,536 MiB.
# JPMS --add-opens flags mirror backend/build.sbt — required for Spark 3.5.x on Java 17+
ENTRYPOINT ["java", \
  "-XX:+UseContainerSupport", \
  "-XX:MaxRAMPercentage=50.0", \
  "-XX:InitialRAMPercentage=33.3", \
  "-XX:+ExitOnOutOfMemoryError", \
  "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED", \
  "--add-opens=java.base/java.lang=ALL-UNNAMED", \
  "--add-opens=java.base/java.lang.invoke=ALL-UNNAMED", \
  "--add-opens=java.base/java.lang.reflect=ALL-UNNAMED", \
  "--add-opens=java.base/java.io=ALL-UNNAMED", \
  "--add-opens=java.base/java.net=ALL-UNNAMED", \
  "--add-opens=java.base/java.nio=ALL-UNNAMED", \
  "--add-opens=java.base/java.util=ALL-UNNAMED", \
  "--add-opens=java.base/java.util.concurrent=ALL-UNNAMED", \
  "--add-opens=java.base/java.util.concurrent.atomic=ALL-UNNAMED", \
  "--add-opens=java.base/jdk.internal.ref=ALL-UNNAMED", \
  "--add-opens=java.base/jdk.internal.misc=ALL-UNNAMED", \
  "--add-opens=java.nio.channels.spi/sun.nio.ch=ALL-UNNAMED", \
  "-Dconfig.resource=application.conf", \
  "-jar", "helio-backend.jar"]
