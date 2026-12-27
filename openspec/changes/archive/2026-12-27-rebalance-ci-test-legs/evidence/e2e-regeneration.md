# Regenerating `e2e/shard-weights.tsv` (HEL-2263)

57 `main` runs: the 44 of the previous table's `# Runs:` line, then the thirteen clean `main` runs since (every leg
green on attempt 1 with 14 reports). The one exception is 52137452251: `e2e (13)` failed on attempt 1 and passed on
attempt 2, and leg 13's report is attempt 2's (`startTime` 2026-12-27T16:57:16Z; the other legs' are attempt 1's).

| Run | commit | branch | event | attempt | result | reports |
| --- | --- | --- | --- | --- | --- | --- |
| 51721806017 | a1e7600e2 | main | push | 1 | success | 14 |
| 51729167983 | a3fb755b5 | main | push | 1 | success | 14 |
| 51739010059 | e401f67d5 | main | push | 1 | success | 14 |
| 51750891981 | 6f3ac786c | main | push | 1 | success | 14 |
| 51866728757 | fef23d2dd | main | push | 1 | success | 14 |
| 51872088642 | ca0b53247 | main | push | 1 | success | 14 |
| 51899300766 | 538c5bc97 | main | push | 1 | success | 14 |
| 52009742991 | 79437e2f6 | main | push | 1 | success | 14 |
| 52016547302 | 01776fa43 | main | push | 1 | success | 14 |
| 52023564505 | 3e0b46921 | main | push | 1 | success | 14 |
| 52077697853 | 9a5696e64 | main | push | 1 | success | 14 |
| 52096747191 | eafddcf19 | main | push | 1 | success | 14 |
| 52137452251 | 8c5e5b1c2 | main | push | 2 | success | 14 |

Artifacts are in `$N/art/<run>/` (`$N` is `.concertino/scratch/HEL-2263/new` in the main checkout);
`$N/list-merged.json` is `DEV_PORT=7695 npx playwright test --list --reporter=json --project=dev` on the merged tree.
These runs had 14 legs, hence `--legs 14`. CI keeps artifacts for 14 days, so the oldest runs can no longer be downloaded.

```bash
runs="$(git show 8c5e5b1c2:e2e/shard-weights.tsv | sed -n 's/^# Runs: //p') 51721806017 51729167983 51739010059 51750891981 51866728757 51872088642 51899300766 52009742991 52016547302 52023564505 52077697853 52096747191 52137452251"
dirs=""; for r in $runs; do dirs="$dirs $N/art/$r"; done
node scripts/e2e-shard.mjs weights --legs 14 --list $N/list-merged.json $dirs > e2e/shard-weights.tsv
```

Run twice into two files: byte-identical (`cmp` exit 0). Generator stderr was empty both times (no result re-attributed
or dropped). Rows:

```
347
ca11d99894321816dfc679b633017c89e3da7b73d75801f07e3432eef652a520  e2e-m1.tsv
ca11d99894321816dfc679b633017c89e3da7b73d75801f07e3432eef652a520  e2e-m2.tsv
```

The plan for this table (no `defaulted` and no `stale` line) is in `plan-17.txt`.
