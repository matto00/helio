# HEL-2131 profile: e2e shard balance, before sample

Source: the 14 runs in `evidence.md` (all ran with the table being replaced, so they are the "before" set), 196 e2e
legs. Job wall = `completed_at - started_at` of each leg's own job (queueing excluded); `Run e2e` = the
"Run e2e suite" step. Runner CPU from each leg's `e2e-runner-shard-N` artifact (`identity.txt`, present for all 196
legs). Numbers are seconds, from the GitHub jobs API, computed with a scratch script.

Rounding convention (applies to every table here): each duration is first computed in seconds from the API
timestamps, medians and means are taken on those unrounded values, and the result is rounded half up to a whole
second only when printed (for example leg 4's median job 901.5 prints as 902, and the 76.6 s imbalance prints as 77).

## Per leg (n = 14 runs each)

| leg | median job | max job | median Run e2e | max Run e2e |
| --- | ---------- | ------- | -------------- | ----------- |
| 1 | 822 | 1156 | 651 | 954 |
| 2 | 781 | 1056 | 612 | 853 |
| 3 | 778 | 1025 | 603 | 823 |
| 4 | 902 | 1177 | 715 | 969 |
| 5 | 790 | 1113 | 614 | 913 |
| 6 | 855 | 1070 | 701 | 898 |
| 7 | 911 | 1300 | 727 | 1080 |
| 8 | 763 | 1188 | 588 | 983 |
| 9 | 839 | 1191 | 677 | 983 |
| 10 | 883 | 1066 | 718 | 858 |
| 11 | 843 | 1121 | 679 | 906 |
| 12 | 848 | 1146 | 678 | 929 |
| 13 | 836 | 1190 | 665 | 968 |
| 14 | 922 | 1088 | 746 | 897 |

Measured imbalance (slowest leg's median `Run e2e` minus the mean of the 14 leg medians): leg 14, 746 s minus 669 s =
**77 s**. Not bounded by the spec; it follows the CPU class each leg drew. The planned spread for the same table was
5 s (`plan-before.txt`).

## Per CPU model (196 legs)

| CPU model | legs | share | mean job | max job | mean Run e2e | legs with job > 1200 |
| --------- | ---- | ----- | -------- | ------- | ------------ | -------------------- |
| Intel Xeon 6975P-C | 99 | 51% | 813 | 987 | 637 | 0 |
| AMD EPYC 9V45 | 25 | 13% | 816 | 1036 | 663 | 0 |
| AMD EPYC 7763 | 23 | 12% | 1120 | 1300 | 912 | 1 |
| AMD EPYC 9V74 | 22 | 11% | 968 | 1155 | 789 | 0 |
| Intel Xeon Platinum 8573C | 17 | 9% | 983 | 1088 | 795 | 0 |
| Intel Xeon 6973P-C | 7 | 4% | 851 | 920 | 691 | 0 |
| Intel Xeon Platinum 8370C | 3 | 2% | 1080 | 1190 | 882 | 0 |

Slowest model: EPYC 7763 (mean job 1120 s, 1.38x the 6975P-C mean), consistent with HEL-2093's "about 1.3x".

## The 20-minute line (1200 s job wall) per run

| run | slowest leg (job) | job s | slowest Run e2e (leg) | step s | legs > 1200 s |
| --- | ----------------- | ----- | --------------------- | ------ | ------------- |
| 49185601508 | 10 | 1054 | 10 | 857 | 0 |
| 49193438456 | 13 | 1085 | 13 | 883 | 0 |
| 49194776405 | 8 | 1188 | 8 | 983 | 0 |
| 49217426528 | 13 | 1113 | 13 | 916 | 0 |
| 49221612962 | 13 | 1137 | 1 | 954 | 0 |
| 49223927083 | 9 | 1190 | 9 | 983 | 0 |
| 49243695094 | 14 | 1078 | 6 | 898 | 0 |
| 49246373178 | 9 | 1191 | 9 | 980 | 0 |
| 49253796899 | 13 | 1190 | 13 | 968 | 0 |
| 49272867908 | 6 | 970 | 6 | 790 | 0 |
| 49291579325 | 12 | 1091 | 12 | 893 | 0 |
| 49297833545 | 4 | 1154 | 4 | 952 | 0 |
| 49318114498 | 4 | 1146 | 4 | 935 | 0 |
| 49324600840 | 7 | 1300 | 7 | 1080 | 1 (leg 7, EPYC 7763) |

This is a statement of main's current state, not a claim of this change: 1 leg of 196 exceeded 1200 s, and the
slowest leg of 4 other runs sat within 12 s of it (1188, 1190, 1190, 1191). The owner accepted the EPYC 7763 tail for
HEL-2093. Within one run the `Run e2e` spread between its slowest and fastest leg (the measured imbalance of that run)
ranged 221 s to 495 s.

## After sample

To be appended after the PR opens (task 3.3): this PR's CI leg times, labelled indicative (a single run, no CPU
control). NOT met at delivery: the >= 5 sequential after runs of the README acceptance bar (main runs after merge do
not exist yet); the post-merge main watch is the confirming measurement.

## Gaps

- Job wall is the job's own start-to-finish, so runner queueing is not in it.
- The leg-to-CPU map comes from the runner artifacts of the same run; legs whose artifact was missing would read
  `absent` (none did).
- Per-leg medians mix CPU classes by construction (a leg draws a different runner each run).
- The "before" runs ran with the old table, so the leg-to-spec assignment differs from run to run only when the main
  tree changed spec files (the table, not the tree, drove assignment for known specs; new specs were on the 55 s
  default).
