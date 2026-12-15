export SBT_OPTS="-Dsbt.color=false"
cd backend && /usr/local/bin/docker-sbt-update.sh && echo "winning list:" && cat /root/.cache/helio-sbt-active-repositories
