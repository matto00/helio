# Mutations (HEL-2248)

Ratio = request CPU / CPU of one immutable `HashMap` of the probe's names, measured by `RequestCpu.belowHashedMap`
(minimum of three back-to-back pairs, process CPU). Allowance 0.8. Raw runner output is committed beside this file as `.txt`.

## R1: the new specs on the pre-HEL-2221 code

Tree: `c7a0af5c916a3242480075663b67e55d9300f3de` (HEL-2221's parent, a detached worktree, removed afterwards). Each file starts
with that tree's `git rev-parse HEAD`, printed by the same command. The five `r1-<Spec>.txt` files are the unmodified new
specs. The `r1-blocked-<Spec>.txt` files are temporary, uncommitted copies with the earlier assertions that stopped the test
before the probe wrapped in `scala.util.Try`; the diff is `r1-temp-copy.diff.txt`. Six probes needed that (the design listed
five; draft save is the sixth because its new warm-up is not refused there and writes 16,000 steps). The ratio is printed
before the request's own status assertion throws, so it counts.

## R2: one mutation on the current code, reverted

Two runs, both on the finished test code:

- **MA, "slow refusal"** (`r2-MA.txt`, and `r2-MA-targets-parameters.txt` for the two probes that a first red probe hid): the shared
  `RequestNameLimits.problem(names)` first builds one immutable `HashMap` of its names and then refuses as before. Every
  refusal in the D2 table (the client-id, config-key, frame-key, column and field checks) reaches its probe's names through that
  one function, so the mutation is "one hashed map of the names before the check" at every site at once. A probe's own
  line is the evidence for it. `r2-MA-targets-parameters.txt` differs from the first run only by a temporary, reverted
  `Try` around the rename-keys and source-headers probes, so the test continues to the next probe (otherwise the first red probe
  stops the test before the targets and parameters lines).
- **M2 + M3** (`r2-M2-M3.txt`): `RequestNameLimits.readStringMap` TreeMap branch off (`if (false && ...)`, HEL-2221 M2) and
  `StepCodecUtil.stringMap` TreeMap branch off (HEL-2221 M3), refusals intact. The source-headers probe is wrapped in the same
  temporary `Try` as above, so its failure text does not show; its ratio line does.

All mutations and temporary test edits are reverted; `git diff` on `backend/src/main` is empty.

| Probe | R1 pre-fix ratio (idle) | R2 mutation | R2 ratio | Predicted (D2) | CPU assertion red? |
| -- | -- | -- | -- | -- | -- |
| draft save | 18.40 (temp copy; not refused, writes the steps) | MA | 2.83 | >= 1.47 | yes (`the request cost ...`) |
| analyze-proposal | 5.39 | MA | 1.20 | >= 1.32 | yes. **Weaker than predicted** (still above 0.8) |
| draft preview step config | 2.77 (3 in the temp-copy run: 2.97) | MA | 1.70 | >= 1.34 | yes |
| draft preview frame row | 4.24 (temp copy) | MA | 1.73 | >= 1.21 | yes |
| rename create, keys | 7.42 (7.04) | MA | 1.31 (1.33 in the second run) | >= 1.09 | yes |
| rename create, targets | 3.29 (temp copy) | MA | 1.47 | >= 1.13 | yes (second run) |
| pipeline create | 5.20 (5.08) | MA | 1.36 (1.31) | >= 1.08 | yes |
| stored-config GET | 2.91 (3.07) | M3 | 2.67 | about 3 | yes |
| source headers | 3.83 (3.94) | M2 (MA: 1.75, 1.55) | 1.63 | about 2 | ratio red; failure text hidden by the temporary `Try` |
| source parameters | 4.58 (temp copy) | M2 (MA: 1.51) | 1.65 | about 2 | yes |
| static dataset create | **none, see below** | MA | 1.43 (1.36) | >= 1.13 | yes |
| dataset schema edit | 6.53 (temp copy) | MA | 1.63 (1.42) | >= 1.15 | yes |

Every R1 ratio except the static probe is at least 2.77 against the floor of 1.6; every R2 ratio is above the 0.8 bar. Weakest
R2 ratios: analyze-proposal 1.20 (predicted 1.32 or more), then rename keys 1.31 and pipeline create 1.31 to 1.36. The
figures here are the measured ones; no reason for the gap to the prediction was investigated.

### The static dataset create probe: R1 does not apply

On c7a0af5c9 the create path for a static dataset builds no hashed map of the column names: `POST /api/data-sources` with
16,000 same-hash columns answers `201 Created` in 330 ms CPU, ratio 0.55 (`r1-blocked-SourceSameHashRequestRoutesSpec.txt`).
The quadratic cost for those columns arrives later, when the dataset is run. So the old-code proof (R1) for this probe is
the status assertion (201 instead of 400), not the CPU assertion; the CPU assertion is proved red by R2 only (MA, 1.43 and
1.36). The driver ruled `keep-with-r2-only` after seeing this.

### Notes

- A pre-fix probe whose request answers another status (draft save and analyze-proposal answer 200) still counts for R1: the
  ratio line is printed before the status assertion throws, and the status assertion is also red.
- The R1 and R2 ratios are same-run ratios printed by the helper; the planning ratios (baseline and request measured in
  separate JVM runs) are not used.
- Machine state differs between the runs (other lanes); `measurements.md` has the green and loaded figures.
