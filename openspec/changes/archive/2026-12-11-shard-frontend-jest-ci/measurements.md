# Measurements (HEL-2076)

## Pre-change: `frontend` job, GitHub API step times, 11 passing runs, 2026-12-10/11

| Run | job | npm test | cred-leak selftest | lint | typecheck |
| -- | --: | --: | --: | --: | --: |
| 48719937266 PR (slowest) | 1176 s | 491 s | 427 s | 76 s | 25 s |
| 48689844371 PR | 1169 s | 490 s | - | 75 s | 25 s |
| 48683549612 main | 1152 s | 469 s | - | 78 s | 25 s |
| 48680040065 PR (fastest) | 864 s | 336 s | 333 s | 52 s | 17 s |
| 8 others | 879-1003 s | 352-400 s | - | 54-72 s | 17-20 s |

Cancelled at the 20-minute limit: runs 48723777012 and 48741413898 (attempt 1), both inside `npm test`.

jest-timing artifact of 48719937266: root jest 129 files / ~54 s wall, frontend jest 1154 files / ~435 s wall, peak
load1 6.6, min MemAvailable 7.5 GB.

Projection: `frontend` without jest ~= 681 s (11.4 min of 20, 43% headroom); each of 3 jest legs ~= 225 s of 600 s.

## Local partition (this PR, `CI=true jest --shard=i/3 --listTests`)

Frontend jest 1164 files: 388 / 388 / 388 (measured by the design-gate skeptic).

## Post-change PR CI times (to be added at Delivery)

| Job / leg | duration | timeout | ratio |
| -- | --: | --: | --: |
| frontend | | 1200 s | |
| frontend-jest 1/3 | | 600 s | |
| frontend-jest 2/3 | | 600 s | |
| frontend-jest 3/3 | | 600 s | |
| `check:jest-shards` step | | | |
