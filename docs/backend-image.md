# Backend image: building and booting it locally

The production backend image is the repository's root `Dockerfile` (a two-stage build: an `sbt assembly` fat jar in a
`builder` stage, copied into a slim JRE `runtime` stage). CD builds and pushes it on a release tag
(`.github/workflows/cd-backend.yml`, see `deployment.md`); the CI `docker-image` job builds it on every PR that runs
the backend suite (a `Dockerfile` change always does; see `ci-suites.md`) so a Dockerfile break fails the PR instead of
the release.

## Build it

```bash
docker build -t helio-backend:local .
```

From the repository root, with no layer cache the first build takes a few minutes. CI passes
`--build-arg BASE_REGISTRY=mirror.gcr.io/library` to pull the base images from Google's mirror of Docker Hub (HEL-1452);
locally the default (`docker.io/library`) is fine.

The builder stage's network steps are bounded and retried (HEL-2142), so a rate-limited Maven Central does not fail the
build on its first answer:

- `scripts/docker-install-sbt.sh` installs sbt from the pinned, SHA-256-verified release tarball (3 attempts, bounded fetches).
- `scripts/docker-sbt-update.sh` resolves sbt's boot artifacts and the build's dependencies: up to 3 attempts, each under a
  180 s wall bound with 15 s connect and 30 s read download timeouts, 10 s then 20 s backoff; odd attempts use
  `scripts/docker-sbt-repositories.txt` (Maven Central, then Google's Central mirror), even attempts
  `scripts/docker-sbt-repositories-mirror-only.txt`. `assembly` then runs under the list that attempt succeeded with and makes
  no network request.
- In CI, `scripts/docker-prepull-base-images.sh` pre-pulls the two base images under the same kind of bound before the build.

## The builder's sbt heap

Every sbt run in the builder stage gets a 4 GB maximum heap (HEL-2278). Without it sbt's runner gives the JVM 1 GB, and
`assembly` ran out of memory once the backend reached about 1,050 main sources. The value is `heap_max` in
`scripts/docker-sbt-update.sh`; it needs no build argument, so CD's plain `docker build` gets it, and it does not touch the
runtime image (whose heap is set by the `Dockerfile`'s `ENTRYPOINT`). The measurement behind it: the compile needs about
1.4 to 1.9 GB.

The build log shows what the JVM really got (`Heap Max Capacity: 4G`, one or more per sbt step). The CI `docker-image` job checks
that with `scripts/check-image-build-heap.sh <build log>` and fails when either step shows another value or none, or when
sbt warns that more than half of a 10 s window went to garbage collection (`were spent in GC`). The second case means the
heap is getting tight: raise `heap_max` before the build runs out. CD does not run the check.

A layer-cached local rebuild prints no heap lines, so to run the check locally build with `--no-cache` and save the whole
output (`docker build --no-cache -t helio-backend:local . 2>&1 | tee <log>`).

## Self-tests

Their self-tests (`npm run selftest:docker-sbt-update`, `selftest:docker-install-sbt`, `selftest:docker-prepull-base-images`)
need no network or docker. The heap check is covered by `selftest:docker-sbt-update`.

## Boot it

The image needs a PostgreSQL database and a few required variables; use placeholders for anything you do not have (never
paste real secrets into a command line you keep in shell history, and never read `infra/.env.deploy` or a `.env` file for
this: nothing here needs them).

```bash
docker run --rm --network host \
  --add-host "$HOSTNAME:127.0.0.1" \
  -e DATABASE_URL=jdbc:postgresql://localhost:5432/helio \
  -e DB_USER=helio -e DB_PASSWORD=helio \
  -e GOOGLE_CLIENT_ID=placeholder -e GOOGLE_CLIENT_SECRET=placeholder \
  -e GOOGLE_REDIRECT_URI=http://localhost:8080/api/auth/google/callback \
  -e PORT=8080 \
  helio-backend:local
```

Then, from another terminal:

```bash
curl -s localhost:8080/health
```

Notes:

- `--add-host "$HOSTNAME:127.0.0.1"` (bash's `$HOSTNAME`; not every machine has a `hostname` command) is needed on a host whose
  own name does not resolve: without it the JVM fails with `UnknownHostException` at start-up (seen while verifying HEL-2138).
- `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET` and `GOOGLE_REDIRECT_URI` are all required at boot (`Main.scala` reads each
  with `requireEnv` and exits with `Missing required environment variable: <name>` when one is empty); any non-empty
  placeholder boots the server, Google sign-in simply will not work.
- `DATABASE_URL`, `DB_USER` and `DB_PASSWORD` must point at a Postgres you control. The Flyway migrations run first, before
  those environment checks, so with no reachable database the JVM exits with a Flyway connection error and never reaches them.
  A database whose user is in the URL (`jdbc:postgresql://localhost:5432/<db>?user=<you>`) needs no `DB_USER`/`DB_PASSWORD`
  (this command was verified that way, against a throwaway database, on an image built from this Dockerfile). `PORT` (or `HELIO_HTTP_PORT`) picks the listening port, default 8080. The full variable list is in `CLAUDE.md` ("Production
  environment variables").
- The container runs as the non-root `helio` user and listens on 8080 inside `--network host`. On a bridge network publish
  it instead (`-p 8080:8080`), drop `--add-host` (Docker already maps the container's own name; `$HOSTNAME` is the host's),
  and point `DATABASE_URL` at an address the container can reach (`localhost` is the container itself there, so use the host's
  address, for example `host.docker.internal` with `--add-host host.docker.internal:host-gateway`).
- Stop the container when you are done (`docker stop <container id>`); it is started with `--rm`, so it removes itself.
