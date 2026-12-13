# HEL-2110: Add a contrast-guard cell for the compact pipeline detail at about 1000 px

## Description

Found while delivering HEL-2099. The state-surface contrast guard has no cell for the pipeline detail's compact spine layout at about 1000 px. Because of that gap, the spine row menu trigger's invisible hover was only caught by hand (HEL-2099 fixed it).

## Acceptance criteria

* Add a guard cell covering the compact spine layout of pipeline detail at about 1000 px, in both themes.
* Prove the cell is red with the HEL-2099 spine-trigger fix reverted, and green on main.
* Keep the guard set's runtime and e2e shard weights reasonable.

## Driver notes (claims to verify)

* Guard cells load via `gotoAndAwaitAppBoot` (e2e/support/appBootWait.ts, HEL-2111); use it, never a plain navigation plus a fixed data-theme wait.
* Find the exact width range where the pipeline detail renders the compact spine layout (do not assume 1000 px) and pick a width inside it with margin on both sides.
* Red proof: revert only HEL-2099's spine row menu trigger hunk (db6bf22f6, PipelineSpine.rowMenu.css), never committed.
* e2e/shard-weights.tsv defaults new spec files to the median; state the effect on the legs if a new file is added.
* HEL-2112 (hel1582 backdrop read) is a separate follow-on; do not fold it in.
