# Gate-in-isolation transcript: scripts/precommit-scope.mjs

- Ticket: HEL-2298
- Target script: `scripts/precommit-scope.mjs`
- Fixture: disposable `mktemp -d` linked-worktree shape (`git worktree add`), never the real repo

## Command

```
(cd /tmp/claude-1000/s/557565933350/scratchpad/HEL-2298/tmp.KroEwjtOxO/fixture-wt && GIT_DIR=/tmp/claude-1000/s/557565933350/scratchpad/HEL-2298/tmp.KroEwjtOxO/main-repo/.git/worktrees/fixture-wt GIT_INDEX_FILE=/tmp/claude-1000/s/557565933350/scratchpad/HEL-2298/tmp.KroEwjtOxO/main-repo/.git/worktrees/fixture-wt/index <invoke scripts/precommit-scope.mjs>)  # GIT_WORK_TREE deliberately unset — see script header
```

Exit code of the target script's own run: `0` (informational — the
corruption verdict below does not depend on this exit code; a gate
script legitimately failing its own check is not fixture corruption).

## Target script output

```
full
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
