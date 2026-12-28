# Gate-in-isolation transcript: scripts/check-no-credential-in-agent-surface.selftest.mjs

- Ticket: HEL-2298
- Target script: `scripts/check-no-credential-in-agent-surface.selftest.mjs`
- Fixture: disposable `mktemp -d` linked-worktree shape (`git worktree add`), never the real repo

## Command

```
(cd /tmp/claude-1000/s/557565933350/scratchpad/HEL-2298/tmp.Qj8yZrueu1/fixture-wt && GIT_DIR=/tmp/claude-1000/s/557565933350/scratchpad/HEL-2298/tmp.Qj8yZrueu1/main-repo/.git/worktrees/fixture-wt GIT_INDEX_FILE=/tmp/claude-1000/s/557565933350/scratchpad/HEL-2298/tmp.Qj8yZrueu1/main-repo/.git/worktrees/fixture-wt/index <invoke scripts/check-no-credential-in-agent-surface.selftest.mjs>)  # GIT_WORK_TREE deliberately unset — see script header
```

Exit code of the target script's own run: `0` (informational — the
corruption verdict below does not depend on this exit code; a gate
script legitimately failing its own check is not fixture corruption).

## Target script output

```
case: pre-existing tree is green before any planting
  ok - baseline exits 0
case: planted fake bcrypt hash under backend/src/test/resources -> FAIL
  ok - planted bcrypt hash fails the gate
  ok - failure names the planted file and 'bcrypt hash'
case: removing the planted bcrypt hash -> PASS
  ok - gate passes again after removal
case: planted real-looking email under backend/src/test/resources -> FAIL
  ok - planted non-placeholder email fails the gate
  ok - failure names the planted file and 'non-placeholder domain'
case: removing the planted email -> PASS
  ok - gate passes again after removal
case: the repo's established dummy bcrypt value + example.invalid -> PASS
  ok - allow-listed dummy hash + placeholder domain does not fail
case: baseline is green before planting an mcp secret literal
  ok - baseline exits 0
case: planted credential-shaped literal under helio-mcp/ -> FAIL
  ok - planted mcp secret literal fails the gate
  ok - failure names the planted file and the credential-shaped-literal message
case: removing the planted mcp secret literal -> PASS
  ok - gate passes again after removal
case: planted real-looking email under helio-mcp/ -> FAIL
  ok - planted non-placeholder email on mcp surface fails the gate
  ok - failure names the planted file and 'non-placeholder domain'
case: removing the planted mcp email -> PASS
  ok - gate passes again after removal
case: planted unacknowledged top-level directory -> FAIL (coverage drift)
  ok - planted top-level directory fails the gate
  ok - failure names the directory and the COVERAGE DRIFT message
case: removing the drift probe directory -> PASS
  ok - gate passes again after removal
case: helio-mcp/ renamed aside -> FAIL (vacuous surface), not coverage drift
  ok - mcp surface matching zero files fails the gate
  ok - failure names the mcp surface and the VACUOUS SURFACE message
case: restoring helio-mcp/ -> PASS
  ok - gate passes again after restoring helio-mcp/
case: SURFACES entry with an unrecognized check name -> throws (CR1)
  ok - unrecognized check name crashes the mutated copy
  ok - error names the unrecognized check
case: SURFACES entry with an empty checks array -> throws (CR1)
  ok - empty checks array crashes the mutated copy
  ok - error names the empty "checks" array
case: SURFACES entry with a duplicate id -> throws (CR2)
  ok - duplicate id crashes the mutated copy
  ok - error names the duplicate id
case: mutation harness with a no-op replacement -> still green
  ok - no-op-mutated copy still passes
case: baseline is green before planting an unreadable mcp file
  ok - baseline exits 0
case: planted credential-shaped literal under helio-mcp/, chmod 000 -> FAIL
  ok - unreadable planted file fails the gate (never reported as scanned)
  ok - failure names the unreadable file and 'cannot read file'
case: restoring mode and removing the unreadable file -> PASS
  ok - gate passes again after removal
case: planted unlistable directory under the assistant surface -> FAIL
  ok - unlistable directory fails the gate
  ok - failure names the directory and 'cannot list directory'
case: restoring mode and removing the locked directory -> PASS
  ok - gate passes again after removal
case: helio-mcp/ replaced by a directory with one unreadable file -> FAIL (access, not bare vacuity)
  ok - surface whose only file is unreadable fails the gate
  ok - failure names the unreadable file AND still reports VACUOUS SURFACE, access before vacuity
case: restoring helio-mcp/ -> PASS
  ok - gate passes again after restoring helio-mcp/
case: baseline is green before planting a transitive banned-import chain
  ok - baseline exits 0
case: planted assistant-surface module transitively importing ConnectorCredentialField -> FAIL
  ok - transitive banned import fails the gate
  ok - failure names the importer file and the banned module and chain
case: removing the planted import-graph chain -> PASS
  ok - gate passes again after removal
case: planted assistant-surface module declaring a 'credential' property -> FAIL
  ok - planted 'credential' property fails the gate
  ok - failure names the file, line, and 'credential'
case: removing the planted 'credential' property module -> PASS
  ok - gate passes again after removal
case: planted assistant-surface module importing an unreadable module -> FAIL (incomplete walk)
  ok - unreadable imported module fails the gate
  ok - failure names the unreadable imported module and the import-graph walk
case: restoring mode and removing the BFS files -> PASS
  ok - gate passes again after removal
case: entry comparison forced false -> non-zero exit, not a silent zero exit (CR-entry)
  ok - forced-false entry comparison does not exit 0 silently
  ok - diagnostic states main() never ran
case: mutation harness with a no-op replacement (entry guard) -> still green
  ok - no-op-mutated copy still passes
case: baseline is green before planting a vendor-prefix secret under openspec/
  ok - baseline exits 0
case: planted vendor-prefix credential under openspec/ -> FAIL
  ok - planted vendor-prefix credential under openspec/ fails the gate
  ok - failure names the planted file and the vendor-prefixed message, never the matched value
case: removing the planted openspec/ vendor-prefix credential -> PASS
  ok - gate passes again after removal
case: planted vendor-prefix credential under docs/ -> FAIL
  ok - planted vendor-prefix credential under docs/ fails the gate
  ok - failure names the planted file and the vendor-prefixed message, never the matched value
case: removing the planted docs/ vendor-prefix credential -> PASS
  ok - gate passes again after removal
case: planted high-entropy API_KEY value under openspec/ -> FAIL
  ok - planted high-entropy named secret fails the gate
  ok - failure names the planted file, identifier and 'high-entropy', never the matched value
case: removing the planted high-entropy secret -> PASS
  ok - gate passes again after removal
case: high-entropy value carrying the 'dummy' marker -> PASS
  ok - hyphenated marker exempts the planted value
case: high-entropy value carrying an underscore-separated marker -> PASS
  ok - underscore-separated marker is normalized and exempts the planted value
case: removing '_'->'-' normalization on a mutated copy -> the same underscore marker goes red
  ok - removing normalization turns the underscore-marker case red
case: removing the marker-convention plant -> PASS
  ok - gate passes again after removal
case: removing the delivery-evidence (openspec) SURFACES entry on a mutated copy -> plant undetected, coverage drift instead
  ok - removing the surface entry still fails (coverage drift), but never names the plant
case: removing 'deliverySecret' from the delivery-evidence checks array on a mutated copy -> plant undetected, gate still passes
  ok - removing the check from the checks array silently stops detecting the plant
case: removing 'deliverySecret' from the needsText disjunction on a mutated copy -> plant undetected, gate still passes
  ok - removing deliverySecret from needsText silently stops detecting the plant
case: docs surface root pointed at a nonexistent path on a mutated copy -> FAIL
  ok - nonexistent surface root fails vacuously, naming the surface and root
case: docs surface declares an unrecognized check name -> throws
  ok - unrecognized check name crashes the mutated copy
  ok - error names the unrecognized check
case: docs and delivery-evidence surfaces declare a duplicate id -> throws
  ok - duplicate id crashes the mutated copy
  ok - error names the duplicate id
case: forced skip with CI set -> hard failure naming the skip and the fatal branch
  ok - forced skip with CI set exits non-zero
  ok - output names the synthetic skipped case
  ok - output carries the fatal-skip-in-CI token and names the skipped case there
  ok - the forced run ran no case
case: forced skip with CI cleared -> non-fatal, still names the skip
  ok - forced skip with CI cleared exits zero
  ok - summary still names the skipped case, and says no case ran
  ok - the forced run ran no case
case: e2e-evidence/ present (planted only if absent) -> real gate PASS
  ok - real gate exits 0 with e2e-evidence/ present
  ok - real gate does not mention e2e-evidence
case: mutated gate without the e2e-evidence entry -> FAIL (pre-fix behavior)
  ok - mutated gate exits 1
  ok - mutated gate names COVERAGE DRIFT for e2e-evidence
case: .gitignore root directory patterns match IGNORED_TOP_LEVEL
  ok - every root-level .gitignore directory is in IGNORED_TOP_LEVEL
  ok - every IGNORED_TOP_LEVEL name is a root-level .gitignore directory pattern
  ok - parser reports a synthetic extra root pattern (check is not vacuous)

check-no-credential-in-agent-surface.selftest: OK
```

## Fixture state — before

- `git rev-parse --is-bare-repository`: `false`
- `git status --porcelain`:
```

```
- `.git` manifest:
```
total 20
drwxr-xr-x 8 matt matt 260 Dec 27 16:23 .
drwxr-xr-x 3 matt matt  60 Dec 27 16:23 ..
-rw-r--r-- 1 matt matt  13 Dec 27 16:23 COMMIT_EDITMSG
-rw-r--r-- 1 matt matt  92 Dec 27 16:23 config
-rw-r--r-- 1 matt matt  73 Dec 27 16:23 description
-rw-r--r-- 1 matt matt  21 Dec 27 16:23 HEAD
drwxr-xr-x 2 matt matt 320 Dec 27 16:23 hooks
-rw-r--r-- 1 matt matt  65 Dec 27 16:23 index
drwxr-xr-x 2 matt matt  60 Dec 27 16:23 info
drwxr-xr-x 3 matt matt  80 Dec 27 16:23 logs
drwxr-xr-x 6 matt matt 120 Dec 27 16:23 objects
drwxr-xr-x 4 matt matt  80 Dec 27 16:23 refs
drwxr-xr-x 3 matt matt  60 Dec 27 16:23 worktrees
```

## Fixture state — after

- `git rev-parse --is-bare-repository`: `false`
- `git status --porcelain`:
```

```
- `.git` manifest:
```
total 20
drwxr-xr-x 8 matt matt 260 Dec 27 16:23 .
drwxr-xr-x 3 matt matt  60 Dec 27 16:23 ..
-rw-r--r-- 1 matt matt  13 Dec 27 16:23 COMMIT_EDITMSG
-rw-r--r-- 1 matt matt  92 Dec 27 16:23 config
-rw-r--r-- 1 matt matt  73 Dec 27 16:23 description
-rw-r--r-- 1 matt matt  21 Dec 27 16:23 HEAD
drwxr-xr-x 2 matt matt 320 Dec 27 16:23 hooks
-rw-r--r-- 1 matt matt  65 Dec 27 16:23 index
drwxr-xr-x 2 matt matt  60 Dec 27 16:23 info
drwxr-xr-x 3 matt matt  80 Dec 27 16:23 logs
drwxr-xr-x 6 matt matt 120 Dec 27 16:23 objects
drwxr-xr-x 4 matt matt  80 Dec 27 16:23 refs
drwxr-xr-x 3 matt matt  60 Dec 27 16:23 worktrees
```

## Real, surrounding repo invariants (before/after; must be identical)

```
BEFORE:
false
ab6773942a1d55c746755f1d03b0dd453e2b42fd
/home/matt/Development/helio                                                                   0c5db38ae [main]
/home/matt/Development/helio/.claude/worktrees/bug/part-delete-removes-saved-rows/HEL-2272     279c4c624 [bug/part-delete-removes-saved-rows/HEL-2272]
/home/matt/Development/helio/.claude/worktrees/feature/load-billed-samples-on-request/HEL-2288 c110d5049 [feature/load-billed-samples-on-request/HEL-2288]
/home/matt/Development/helio/.claude/worktrees/feature/signed-webhook-deliveries/HEL-2271      cdce2fcaa [feature/signed-webhook-deliveries/HEL-2271]
/home/matt/Development/helio/.claude/worktrees/feature/snowflake-source/HEL-542                00c723f01 [feature/snowflake-source/HEL-542]
/home/matt/Development/helio/.claude/worktrees/feature/token-keeps-tls-verification/HEL-2281   1f1bb40bb [feature/token-keeps-tls-verification/HEL-2281]
/home/matt/Development/helio/.claude/worktrees/task/faster-self-tests/HEL-2298                 ab6773942 [task/faster-self-tests/HEL-2298]
/home/matt/Development/helio/.claude/worktrees/task/rebalance-ci-test-legs/HEL-2263            90aed1cff [task/rebalance-ci-test-legs/HEL-2263]

AFTER:
false
ab6773942a1d55c746755f1d03b0dd453e2b42fd
/home/matt/Development/helio                                                                   0c5db38ae [main]
/home/matt/Development/helio/.claude/worktrees/bug/part-delete-removes-saved-rows/HEL-2272     279c4c624 [bug/part-delete-removes-saved-rows/HEL-2272]
/home/matt/Development/helio/.claude/worktrees/feature/load-billed-samples-on-request/HEL-2288 c110d5049 [feature/load-billed-samples-on-request/HEL-2288]
/home/matt/Development/helio/.claude/worktrees/feature/signed-webhook-deliveries/HEL-2271      cdce2fcaa [feature/signed-webhook-deliveries/HEL-2271]
/home/matt/Development/helio/.claude/worktrees/feature/snowflake-source/HEL-542                00c723f01 [feature/snowflake-source/HEL-542]
/home/matt/Development/helio/.claude/worktrees/feature/token-keeps-tls-verification/HEL-2281   1f1bb40bb [feature/token-keeps-tls-verification/HEL-2281]
/home/matt/Development/helio/.claude/worktrees/task/faster-self-tests/HEL-2298                 ab6773942 [task/faster-self-tests/HEL-2298]
/home/matt/Development/helio/.claude/worktrees/task/rebalance-ci-test-legs/HEL-2263            90aed1cff [task/rebalance-ci-test-legs/HEL-2263]
```

Real-repo tripwire: **PASS**

## Verdict

**PASS**
