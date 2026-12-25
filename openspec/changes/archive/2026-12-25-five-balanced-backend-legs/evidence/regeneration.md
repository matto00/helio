# Regenerating `backend/project/test-suite-weights.tsv` (HEL-2267)

Runs read (main, all four backend legs green on attempt 1), newest first:

| Run         | main commit |
| ----------- | ----------- |
| 51824757211 | d398d6561   |
| 51791138037 | 20e0bbe36   |
| 51750891981 | 6f3ac786c   |
| 51739010059 | e401f67d5   |
| 51729167983 | a3fb755b5   |

`extra-rows.tsv` holds the 27 rows for suites not on main: HEL-604's 22 (unchanged from
`origin/feature/webhook-ingest-source/HEL-604` at 113ebd523) and HEL-2264's five (its lane's local JUnit seconds + 1.0).

Run from the repo root. `$S` is an empty scratch directory outside the repo; `$E` is this `evidence/` directory.
The CI JUnit artifacts are kept for 14 days, after which step 1 can no longer download them.

```bash
# 1. fetch and keep only the reports each leg really produced
"$E/fetch-junit.sh" "$S" backend/project/extract-fresh-junit.py \
  51824757211 51791138037 51750891981 51739010059 51729167983   # needs "$S/zips" to exist

# 2. generate from the five runs
cd backend
J="$S/junit"
python3 -I project/gen-test-suite-weights.py --setup project/test-suite-setup.tsv \
  51824757211="$J/51824757211" 51791138037="$J/51791138037" 51750891981="$J/51750891981" \
  51739010059="$J/51739010059" 51729167983="$J/51729167983" > "$S/gen.tsv"

# 3. generator header, one line naming the extra rows, then all rows in suite-name order
{
  head -n1 "$S/gen.tsv"
  echo "# Rows not from those runs, for suites not on main when regenerated (HEL-2267): HEL-604's 22 suites (every name contains Webhook), as on its branch; HEL-2264's SqlOpenConnectionSpec and four SqlStepLimit* suites (local JUnit seconds + 1.0). See evidence/regeneration.md of change five-balanced-backend-legs."
  { tail -n +2 "$S/gen.tsv"; cat "$E/extra-rows.tsv"; } | LC_ALL=C sort -t$'\t' -k1,1
} > project/test-suite-weights.tsv
```

Generator stderr on this regeneration: `setup rows applied: 143 of 143`.
Result: 1,474 rows (1,447 from the runs + 27 extra), no duplicate names.
