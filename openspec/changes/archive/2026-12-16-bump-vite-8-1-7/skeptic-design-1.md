## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD a0e7e124df8e54560bcf19774605bf895de66bfa (equal to the local `origin/main` ref). The planning artifacts are uncommitted.

### What I verified (with evidence)

- **The 18-package table is exact.** On my own copies of the two manifest files (node 22.23.2, npm 10.9.8) I ran
  `npm install vite@8.1.7 --save-dev --package-lock-only --ignore-scripts`, then compared every `packages` entry on all
  fields. 975 entries before and after. The differences are vite 8.1.6 -> 8.1.7, rolldown 1.1.5 -> 1.1.8, all 15
  bindings 1.1.5 -> 1.1.8, the nested `@napi-rs/wasm-runtime` 1.2.5 -> 1.1.6, and the `<root>` mirror. Every moved
  package is `dev: true`. No binding is dropped. `package.json` changes one line, `^8.1.6` to `^8.1.7`.
- **Red and green.** `npm audit` on the base copy reports one critical, GHSA-p4f5-76q4-ffq7, range 8.0.0 - 8.1.6. On the
  bumped copy it reports 0 vulnerabilities, exit 0. I did not run audit-ci itself; tasks 1.1 and 2.2 do.
- **8.1.7 is the right target.** The GitHub advisory lists `>= 8.0.0, < 8.1.7`, first patched 8.1.7.
- **Why each package moves.** Registry: vite 8.1.7 requires rolldown `~1.1.7` and its other ranges are unchanged.
  `@rolldown/binding-wasm32-wasi` asked for `^1.1.6` of the wasm runtime in 1.1.5 and pins `1.1.6` exactly in 1.1.6,
  1.1.7 and 1.1.8, so the downgrade is upstream's pin, as design.md says.
- **rolldown 1.1.8 over 1.1.7.** The 1.1.8 release notes contain only "build linux-x64-gnu binding for baseline x86-64
  CPUs (#11618)". Decision 2 holds.
- **Provenance.** vite, rolldown, the linux-x64 gnu and musl bindings, the wasm binding and the wasm runtime: old and
  new versions are all published by GitHub Actions trusted publishing with SLSA attestations, from the same repository
  and workflow file in each case. The only ref change is rolldown `main` -> `v1.1`, and its 1.1.6 notes record the
  maintenance-branch set-up. No install scripts, no deprecations. Publish dates: vite 8.1.7 2026-11-09, rolldown 1.1.8
  2026-11-11, wasm-runtime 1.1.6 2026-06-24. I sampled 3 of the 15 bindings; task 1.5 covers all of them.
- **Acceptance criteria to tasks.** Patched version: 1.3, 1.4. Security job and no allowlist entry: 1.1, 2.2, C2; the
  six commands match the six audit steps in `ci.yml`. No unrelated changes: 1.4, 2.7. Build, dev server and proxy: 2.3
  to 2.6. Clean `npm ci`: 2.1. Nothing is uncovered, and no task goes beyond the ticket and brief.
- **No contract change**, so `skip_specs: true` is right. No placeholders or contradictions found.

### Verdict: CONFIRM

### Non-blocking notes

- Task 1.3 omits `--package-lock-only`, unlike the probe, so it runs against an installed `node_modules`. Task 1.4
  catches any difference; a mismatch there is a stop, not something to explain away.
- Tasks 2.5 and 2.6 do not name the lane-private database. The brief's C14 and C1 (exported `DATABASE_URL`, and the
  keyless `lane-start` for `e2e:prod-build`) must be passed to the executor.
- `npm audit signatures` checks only packages installed on this platform, so task 1.5 is the real check for the
  other platforms' bindings.
- The picomatch allowlist comment in `frontend/.audit-ci.jsonc` has a review-by date of 2026-12-17, and `npm audit`
  without an allowlist now reports 0 on the bumped lockfile. Those entries may be removable, but C2 rightly keeps that
  out of this change.
