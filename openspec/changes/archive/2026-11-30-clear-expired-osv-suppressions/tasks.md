## Standing Constraints

- [C1] Never read/print any .env file or run env-dumping commands; start servers only via start-servers.sh.
- [C2] Quoted heredocs only (<<'EOF').
- [C3] No pkill/pgrep/killall; exact PIDs only; stop servers with stop-servers.sh.
- [C4] nice -n 19; sbt -J-Xmx3g; jest 3 workers; Playwright 2 workers total.
- [C5] Bash timeout 600000; sbt testFull in shards that finish under it; no background run past the tool timeout.
- [C12] Red first, committed as .txt before implementation; mutation-check every new assertion.
- [C13] Scratch and tool output in the MAIN checkout's .concertino/scratch/HEL-1893/, never /tmp or the worktree.
- [C14] Lane-private DB helio_hel1893 (jdbc:postgresql://localhost:5432/helio_hel1893, DB_USER=$USER), exported in the
  same command as every DB-touching run; ANTHROPIC_API_KEY empty.
- [C15] No Spark version change, no source/API change for an upgrade; escalate instead (design D7).

## 1. Red evidence (before any build change)

- [x] 1.1 Re-read the three advisories and the candidate fixed versions from osv.dev; note any difference from design.md
- [x] 1.2 Generate the SBOM on the unmodified branch; install osv-scanner v2.5.1 into scratch; run it unsuppressed
      (empty config) and with the current `osv-scanner.toml` + the ci.yml CVSS>=7 jq filter
- [x] 1.3 Record both outputs (ids reported, failing groups) as `.txt` in `evidence/`; commit before editing build.sbt
- [x] 1.4 Record the before classpath (`show Compile/dependencyClasspath` module list) in scratch

## 2. Upgrade

- [x] 2.1 Add `io.airlift:aircompressor` 2.0.3 to `dependencyOverrides` with a HEL-1893 comment
- [x] 2.2 Add `org.apache.zookeeper:zookeeper` and `zookeeper-jute` 3.8.6 to `dependencyOverrides` with a comment
- [x] 2.3 Diff the after classpath against 1.4; record every changed module; stop on any new module or downgrade (D3)

## 3. Linkage tests (D5)

- [x] 3.1 ORC aircompressor-backed codec round-trip (LZ4 and SNAPPY) + jar-version assertion
- [x] 3.2 Curator client create/start/close with no LinkageError + ZooKeeper jar-version assertion
- [x] 3.3 Mutation: revert each override in turn, confirm its version assertion fails, restore; record output

## 4. Suppressions and scan

- [x] 4.1 Remove the three `[[IgnoredVulns]]` entries; rewrite the header (D6); fallback per D7 only if needed
- [x] 4.2 Regenerate the SBOM; run the unsuppressed scan and the CI invocation + jq filter; record green output in
      `evidence/`; the suppression id set equals the unsuppressed scan's id set
- [x] 4.3 Re-verify ZooKeeper reachability (SPARK_MASTER_URL / spark.deploy.recoveryMode) and record it in `evidence/`

## 5. Verification

- [x] 5.1 Full backend suite (`sbt testFull`) in shards, lane DB, all green
- [x] 5.2 Pre-commit hooks pass; files-modified.md lists every touched file
