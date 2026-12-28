# Never old code, on the real backend (task 3.2)

sbt 2.0.9, the real build, in a detached worktree at commit 8f3011aba with its own sbt store
(`-Dsbt.global.localcache=<scratch>/proof/home/.cache/sbt`), `nice -n 19 sbt -J-Xmx6g ... -batch compile`, one at a time.
The raw output is in `never-old-code/`; `never-old-code/proof.sh.txt` is the script that ran the steps.

## The store was private

`sbt "show Global/localCacheDirectory"` answered with the private `.../proof/home/.cache/sbt/v2` (`0-location.txt`).
The shared `~/.cache/sbt` did change meanwhile (two other lanes were running sbt tests), so a file count alone shows
nothing. Instead, after each compile the files newer than its start in the shared store were compared by name with the
private store: none was in both (last line of each `compile` step in `*-steps.txt`; `1-main-full` printed 22 new shared
files, 0 in both). Every link under `target/out` points into the private store.

## Method

The "main" side is the branch plus four probe sources in `backend/src/main/scala/hel2312probe/`. After its full compile,
`backend/target/out` and the store were tarred as the cache action does (zstd). Each case then deleted both, gave every
source a fresh file time, unpacked, ran `scripts/ci-e2e-compile-cache.sh check` and compiled.

| Probe | Main side | Checkout side (cases b to d) |
|---|---|---|
| `Hel2312Const.Tag` (`final val`, inlined by scalac) | `hel2312-old-constant` | `hel2312-new-constant` |
| `Hel2312Inlines.tag` (reads the constant, never edited) | | |
| `Hel2312Body.answer` (method body) | `hel2312-old-body` | `hel2312-new-body` |
| `Hel2312Gone` | present | source deleted |

## Results

| Case | Restored state, before compile | sbt compiled | After compile |
|---|---|---|---|
| main side | | 1,123 sources (1,119 and 4 probes) | 6,450 class files |
| (a) unchanged sources, fresh times | 6,450 class files | 0 (`cache 100%`, 1 s) | identical class hashes |
| (b) + (c) two files edited, one deleted | the control: all old values, `Hel2312Gone` present | 2 (the edited files), then 1 (`Hel2312Inlines`), 5 s | new values in all three, `Hel2312Gone$.class` absent, 6,448 class files |
| (d) `target/out` archive cut off at 60 % | 4,973 of 6,450 class files, old values, **no dangling link** | `check ""` deleted `target/out` and the store with a warning; then 1,122 sources (all), 46 s | new values, `Hel2312Gone$.class` absent, 6,448 class files |

(d) is the case the link check cannot see: only the empty matched key, which the cache action reports for a failed
unpack, identifies it.

`6-counts.txt` is the count `e2e-backend.sh wait` computes, run over these four real sbt logs (with the `running (fork)`
line that `sbt run` adds): 1123, 0, 3, 1122. This proof showed that sbt 2 compiles the build definition into
`target/out/jvm/scala-3.8.4/backend-build/classes`, which the first version of that count took for an unknown directory
(`red-build-definition-path.txt`).

This is recorded evidence, not a permanent test (design.md, Verification).
