# Regenerating `backend/project/test-suite-weights.tsv` (HEL-2263)

Runs read: eight `main` pushes on the five-group layout, all five backend groups green on attempt 1 (in 51907297012
and 52001111270 one e2e leg failed on attempt 1; the backend legs did not rerun).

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

The JUnit reports of each leg were kept with `backend/project/extract-fresh-junit.py`, into `$N/junit/<run>/<leg>/`
(`$N` is `.concertino/scratch/HEL-2263/new` in the main checkout). CI artifacts are kept for 14 days.

```bash
cd backend
args=""; for r in 51866728757 51872088642 51899300766 51907297012 52001111270 52009742991 52016547302 52023564505; do args="$args $r=$N/junit/$r"; done
python3 -I project/gen-test-suite-weights.py --setup project/test-suite-setup.tsv $args > project/test-suite-weights.tsv
```

The file is the generator's output unchanged: no hand-added rows. Generator stderr:

```
gen-test-suite-weights: setup rows applied: 143 of 143
```

## Suites without a row

Concrete `*Spec`/`*Test`/`*Suite` classes declared in the tracked files of `backend/src/test/scala`, against the rows
(a source scan, not sbt's `definedTests`, which would compile the tests):

```
declared test classes: 1489; table rows: 1489
declared, no row (0): none
row, not declared (0): none
```

## The Scala planner on the new table

```
[info] ans: String = rows 1489; TestShards.lpt into 5: suites 294/299/299/298/299, weight-s 1023/1023/1023/1022/1023; exact: Right(())
```
