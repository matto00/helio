## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `ee58f7e5c52dc7ab4c26f29810b0d04e28b7fc8a`.

### What I verified (with evidence)

- **Spawn cwd:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=task/sql-config-shape-spec-loopback/HEL-2102`.
- **Base and main movement:** `resolve-review-base.sh <wt> main origin` returned `33ca086cb7a7d7080510400448a3464b86378ab5`. After `git fetch origin main`, `origin/main` is still `33ca086cb`, and `git merge-base HEAD 33ca086cb` is `33ca086cb`. Main has not moved since the branch point.
- **Scope:** `git diff 33ca086cb...HEAD --stat` shows one Scala file, `SqlConnectorConfigShapeSpec.scala` (+62/-14 lines, 122 lines in total), plus files in the change directory. `backend/src/main` has no diff. The worktree is clean apart from the evaluator's untracked `evaluation-2.md`.
- **AC1 (loopback or `.invalid` hosts):** I read the whole file.
  - `publicResolver` (93.184.216.34) is gone. The default host is now `db.example.invalid`.
  - Every resolver passed to a path that resolves is a `RecordingResolver`, which answers only `InetAddress.getLoopbackAddress`.
  - `grep -nE "93\.184|example\.com|getByName|defaultResolveHost"` on the spec finds nothing.
  - The `validateConfigShape` and `buildJdbcUrl` cases never resolve a host.
  - So no regression in this spec can dial a public address.
- **AC2, all assertions pass:** I ran `nice -n 19 sbt -J-Xmx3g "testOnly ...SqlConnectorConfigShapeSpec"` fresh, in a detached worktree at HEAD. Result: `Tests: succeeded 27, failed 0`. That is the same 27 tests as the original. The evaluator's `base.txt` also shows 27/0.
- **AC2 and the driver's trap (which branch refuses each case):** I ran my own mutations on the new spec in a detached scratch worktree, reverted them and removed the worktree.
  - **(c) the `validateConfigShape` call removed from `connect`.** This mutation was GREEN on the original spec. Result: RED 2 of 27.
    - The connect case fails at `List("localhost") was not equal to List() (:79)`: the resolver was asked.
    - The execute case fails with `"Egress refused: Host 'db.example.invalid' resolves to a disallowed address" did not include substring "Unsupported SQL dialect 'oracle'" (:90)`.
    - So the loopback-guard refusal does not pass silently in place of the dialect refusal. The spec catches the change of branch.
  - **(e) the host charset pattern accepts everything.** This mutation was GREEN on the original spec. Result: RED 1, `host 'a?b': "... does not round-trip through URI parsing" did not include substring "contains a disallowed character" (:110)`. The test now names which branch refused.
  - **(g') charset, URI-constructor and round-trip refusals all routed to `checkResolvedHost`.** This is the exact trap: every URL-syntax host reaches the loopback resolver, where the real denylist refuses it, so a bare `isLeft` would pass. Result: RED 1, `host 'a?b': List("a?b") was not equal to List() (:107)`.
  - **The baseline pins the branch for each host.** The 5 charset hosts must say "contains a disallowed character". `h:5432` and `h\n` must start with `Invalid host:` and must not say that. All of this passes at HEAD. So `h\n` passes the charset pattern and is refused at the URI stage, as the spec comment says.
- **The evaluator's mutation logs** at `/home/matt/Development/helio/.concertino/runs/HEL-2102/evidence/.concertino/scratch/HEL-2102/eval-mut-out/`:
  - `h.txt`: `Tests: succeeded 24, failed 3`. The dial reached only the loopback listener (`List(58490, 58502) was not equal to List(58502) (:78)`), and the outcome was a MySQL `CommunicationsException`. So even a regression that gets past both `validateConfigShape` and `buildJdbcUrl` stays on loopback.
  - The original-spec column of `red-original-spec-mutations.txt` shows (c) and (e) GREEN, which is the gap. The new spec closes both, as reproduced above.
- **Constraint C1:** I ran no mutation against the original spec. All my runs used the new spec, which resolves to loopback only.
- **UI:** not applicable. This is a backend test-only change, so no servers were started.

### Verdict: CONFIRM

### Non-blocking notes
- `val Left(msg) = result` inside `withClue` would drop the host clue on a `MatchError`. This is cosmetic; the evaluator noted it too.
- Under mutation (c), the execute assertion fails first, so the `testConnection` half is not separately shown red for the message. Its `resolver2.asked shouldBe Nil` still guards it.
- The ledger cites scratch log paths, which are swept after merge. Durable copies exist under `.concertino/runs/HEL-2102/evidence/`.
