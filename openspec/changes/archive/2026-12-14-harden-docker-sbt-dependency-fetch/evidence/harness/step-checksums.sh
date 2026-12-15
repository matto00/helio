export SBT_OPTS="-Dsbt.color=false"
cd backend && SBT_UPDATE_ATTEMPTS=1 /usr/local/bin/docker-sbt-update.sh >/dev/null 2>&1 || { echo "update did not succeed"; exit 1; }
cache=/root/.cache/coursier/v1/https/maven-central.storage-download.googleapis.com
total=0; ok=0; missing=0; mismatch=0
while IFS= read -r f; do
  total=$((total + 1))
  if [ ! -s "$f.sha1" ]; then missing=$((missing + 1)); echo "NO .sha1 SIDECAR: $f"; continue; fi
  want="$(tr -d ' \n' <"$f.sha1" | cut -c1-40)"
  got="$(sha1sum "$f" | cut -c1-40)"
  if [ "$want" = "$got" ]; then ok=$((ok + 1)); else mismatch=$((mismatch + 1)); echo "SHA-1 MISMATCH: $f"; fi
done < <(find "$cache" -type f \( -name '*.jar' -o -name '*.pom' \) | sort)
echo "mirror artifacts fetched: $total; sidecar .sha1 present and equal to sha1sum of the file: $ok; missing sidecar: $missing; mismatch: $mismatch"
[ "$total" -gt 0 ] && [ "$missing" -eq 0 ] && [ "$mismatch" -eq 0 ]
