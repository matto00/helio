# Regenerating `backend/project/test-suite-weights.tsv` (HEL-2263)

Runs read: eleven `main` pushes on the five-group layout, all five backend groups green on attempt 1 (in 51907297012,
52001111270 and 52137452251 one e2e leg failed on attempt 1; the backend legs did not rerun).

| Run | main commit |
| --- | --- |
| 51866728757 | fef23d2dd |
| 51872088642 | ca0b53247 |
| 51899300766 | 538c5bc97 |
| 51907297012 | 92dcc42bf |
| 52001111270 | ad2f6335d |
| 52009742991 | 79437e2f6 |
| 52016547302 | 01776fa43 |
| 52023564505 | 3e0b46921 |
| 52077697853 | 9a5696e64 |
| 52096747191 | eafddcf19 |
| 52137452251 | 8c5e5b1c2 |

The JUnit reports of each leg were kept with `backend/project/extract-fresh-junit.py`, into `$N/junit/<run>/<leg>/`
(`$N` is `.concertino/scratch/HEL-2263/new` in the main checkout). CI artifacts are kept for 14 days.

```bash
cd backend
args=""; for r in 51866728757 51872088642 51899300766 51907297012 52001111270 52009742991 52016547302 52023564505 52077697853 52096747191 52137452251; do args="$args $r=$N/junit/$r"; done
python3 -I project/gen-test-suite-weights.py --setup project/test-suite-setup.tsv $args > project/test-suite-weights.tsv
```

The file is the generator's output unchanged: no hand-added rows. Run twice into two files: byte-identical. Generator
stderr:

```
gen-test-suite-weights: setup rows applied: 143 of 143
```

## Suites without a row

Concrete `*Spec`/`*Test`/`*Suite` classes declared in the tracked files of `backend/src/test/scala` of the merged tree,
against the rows (a source scan, not sbt's `definedTests`, which would compile the tests):

```
declared test classes: 1531; table rows: 1531
declared, no row (0): none
row, not declared (0): none
```

The split the Scala planner makes of these classes over six legs is in `green-six-legs.txt`.
