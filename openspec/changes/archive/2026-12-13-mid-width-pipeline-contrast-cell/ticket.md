# HEL-2119: Add a contrast-guard cell for pipeline detail between 1066 and 1249 px

## Description

HEL-2110 measured the pipeline detail layouts: the compact spine applies from 769 to 1065 px, and the three-column layout starts at about 1250 px. Between them (about 1066 to 1249 px) the page shows regular spine rows with the "Output" disclosure toggle, and no contrast-guard cell covers it. The existing 1100 px guard entry measures only /home and /connectors.

## Acceptance criteria

* A guard cell covers pipeline detail at a width inside 1066-1249 px (measure the range again first), in both themes, loading through `gotoAndAwaitAppBoot`.
* It is proved red by a mutation (for example removing the `.live-output__toggle` hover rule HEL-2110 added), and green on main.
* Runtime is measured and kept small.

## Driver notes (claims to verify)

* Read HEL-2110's archived change (`openspec/changes/archive/2026-12-13-compact-spine-contrast-cell/`) first; re-measure the range on current main before choosing the width.
* If the measurement shows a real contrast failure in that range, it is a finding: fix it in this PR only if small and in scope, else raise a follow-up triage.
* Any file this PR creates or grows past ~400 lines is split in this PR.
* HEL-2120 (gradient backgrounds contrast) and HEL-2138 (Dockerfile) run in other lanes; merge main before the final gate.
