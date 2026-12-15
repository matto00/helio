export SBT_OPTS="-Dsbt.repository.config=/tmp/sim-repos.txt -Dsbt.override.build.repos=true -Dsbt.color=false"
cd backend && sbt --server -batch update && \
    if [ -e /root/.cache/sbt/boot/sbt-launch ]; then echo "ERROR: sbt downloaded a launcher jar into /root/.cache/sbt/boot/sbt-launch; the pinned tarball should supply it" >&2; exit 1; fi
