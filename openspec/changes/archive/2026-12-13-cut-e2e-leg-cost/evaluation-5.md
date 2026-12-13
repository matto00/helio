## Evaluation Report — Cycle 5 (evaluation-5.md)

Reviewed head: `47db52b30ac53d48eb87a42def9344ecaaea45e5`. The delta since my cycle 4 FAIL on `e020e8cac` is one
commit, 47db52b30. The owner ruling `extend-final-gate` is recorded at `events.jsonl` line 79, `answer_source: human`,
escalation `HEL-2093-1797202326766-33c072`.

My evidence for this cycle is in `.concertino/runs/HEL-2093/evidence/eval1/c5/`: the job walls from the API and every
leg's `identity.txt` for both runs. I downloaded all of it myself this cycle with `gh run download` and
`gh api .../jobs?filter=latest`.

### Scope of the delta
`git diff --stat e020e8cac 47db52b30` touches three files:
- `measurements.md`: +9/-2.
- `evaluation-4.md`: committed. It is byte-identical to its durable copy.
- `skeptic-final-5.md`: committed.

There is no code, test, weights, spec or config change.

### Phase 1: Spec Review — PASS
I compared the corrected paragraph (`measurements.md` lines 306-318) with the API and the runner artifacts.

**Run 49167704578** (head c88ca3aa3): attempt 1, all 26 jobs succeeded.

| leg | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 | 10 | 11 | 12 | 13 | 14 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| job s | 765 | 886 | 752 | 1043 | 1319 | 762 | 1026 | 717 | 803 | 1078 | 768 | 1087 | 1074 | 1086 |
| CPU | 6975P-C | 9V74 | 6975P-C | 8573C | 7763 | 6975P-C | 7763 | 6975P-C | 6975P-C | 7763 | 9V45 | 7763 | 7763 | 8370C |

Every figure in the paragraph matches:
- The five 7763 legs (5, 7, 10, 12, 13) and their times. The 7763 mean is 5584 / 5 = 1116.8 s, and only leg 5 is over
  1200 s.
- Each non-7763 leg and its class.
- The run mean of 940.4 s, the 1.40x leg factor, and the 119 s and 181 s margins.

**Run 49172184107** (head e020e8cac): attempt 1, all 26 jobs succeeded.

| leg | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 | 10 | 11 | 12 | 13 | 14 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| job s | 1017 | 757 | 783 | 842 | 1225 | 776 | 896 | 682 | 828 | 904 | 770 | 1055 | 1063 | 827 |
| CPU | 6975P-C | 6975P-C | 6975P-C | 6975P-C | 7763 | 6973P-C | 9V74 | 6975P-C | 6975P-C | 9V74 | 6975P-C | 8370C | 7763 | 6975P-C |

These match too:
- All 14 job walls and the mean of 887.5 s.
- Leg 5 on a 7763 at 1225 s, 25 s over the line.
- The other 7763 leg is leg 13 at 1063 s, and leg 12 is the Xeon 8370C at 1055 s.
- "Leg 5 over 1200 s on a 7763 in two consecutive green runs" is correct.

**Consistency.** The sentence "This is a second 7763 leg over the 20-minute line" is still accurate. Leg 5's 1319 s
is the second 7763 leg over the line across this change's runs, after the 1210 s counting-attempt leg. Neither
observation is folded into the counting tables, as the paragraph says. The 1225 s leg of the next run is reported
separately and is not miscounted.

`npx openspec validate cut-e2e-leg-cost --type change --strict` reports the change is valid.

### Phase 2: Code Review — PASS
The delta is docs only. `format:check` exits 0 and `check:openspec` is clean. The cycle 3 code verification is
unchanged.

### Phase 3: UI Review — N/A
No trigger matches.

### CI
- **47db52b30:** run 49176075681 was queued at review time.
- **e020e8cac:** run 49172184107 completed success.
- Nothing was rerun.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- In the paragraph, "This is a second 7763 leg ..." now follows the list of non-7763 classes, so "This" reads loosely.
  "Leg 5's 1319 s is the second 7763 leg over the 20-minute line" would be clearer.
- The owner-ruling sentence after the 49172184107 entry says "for this observation as well". The ruling at line 61
  answered escalation `...-296404`, which was about the 1319 s leg. The 1225 s leg was only mentioned to the owner in
  the extend-final-gate escalation at line 77, as "also covered by your acceptance", and the owner answered
  `extend-final-gate`, not an explicit accept. If the record should be exact, say the line 61 ruling covers run
  49167704578.
- Confirm that run 49176075681 finishes green before merge.
