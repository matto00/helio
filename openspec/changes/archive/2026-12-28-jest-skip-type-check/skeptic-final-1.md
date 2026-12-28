## Skeptic Report — final gate (round 1, skeptic-final-1.md): HEL-2302, HEL-2308 and HEL-2295

Reviewed: edd4a97d3ae91bb4bdd04b3879cf90ec514870dc against origin/main cc598434d (resolved live; the merge base is main's head).

### What I verified (with evidence)

**Gates.** Read, not rerun: the hook log of fc632e992 (root 143 suites / 1,440 tests, frontend 1,425 / 14,223, no type
error) and the gate records on ebf6ec656 (lint, format, three type checks, tokens, OpenSpec, Dependabot, all exit 0).
Later commits change only files under `openspec/`. Run by me on this head: the coverage guard, 8 of 8;
`check:dependabot`, OK; its self-test, 39 of 39.

**HEL-2302**
- *Every compiled file is covered, in CI and the hook: met.* On a disposable copy of HEAD all three type checks exit 0.
  With a planted `number = "x"` in `frontend/src/**/*.test.tsx`, `helio-mcp/src/*.test.ts`, `e2e/` and `scripts/lib/` each
  one exits 2 and names the file. A type re-exported without `type` is refused too (TS1205), so the check rejects code that
  Jest would compile wrongly. The eleven recorded hook refusals cover the other kinds. The guard ties every tracked
  `.ts`/`.tsx` file, the npm scripts, the hook lines and CI's `frontend` steps together, and its recorded mutations are red.
- *The saving is measured: met locally.* 497 s to 192 s (frontend) and 59 s to 13 s (root) cold; no change warm.
  `evidence/times.txt` agrees with the table. The CI saving is still open and has to be read from the PR.
- *No test changes its result: met.* Same titles and outcomes; only the guard's 8 tests are new.
- The `helio-mcp` source diff is comments, apart from HEL-2308's two texts.

**HEL-2308**
- *Nothing of "Read a sample" under a floating button: met.* My own hit test (`elementFromPoint` on every control in the
  tab body, 5px scroll steps) found 0 points taken by the bar on Steps, Preview and Runs at 390x844 and 320x568, idle and
  with a draft, and at 667x375 with a draft and with draft plus notice. Every offer is fully visible at some position,
  except in the notice state below. Control: with the old absolute bar put back, the same probe counts 157.
- *A test fails if they overlap again: met.* The walk in `hel2288` clips to the body, uses the 44px hit area and asserts that
  offers and pills exist and meet in height. Recorded red on the old page and with the bar made absolute again.
- *Two tool texts name both sources: met* (`read.ts`, `outputs.ts`).
- Removed Jest check on the bar's measured height: the property is gone; `hel1582` AC3 is the named survivor.
- Design: I looked at both themes at 390, 320 and 667x375. Pills, chip and nav keep their look, the clip line above the pills
  has no hard edge, light and dark match, and the CSS uses tokens only. DESIGN.md states the new rule. The only console errors
  are 401 `/api/auth/me` before login and 404 `/schedule` for a pipeline without one.

**HEL-2295**
- *Clearly fewer PRs, number stated:* one npm bundle over three directories, one for actions, one for sbt. Replay: 4.8 a week
  before, 2.6 to 3.5 after. The measuring command and its date are in the doc.
- *Families together, majors apart:* a family group takes every level, is excluded by name from the bundle, and no other group
  takes majors. The check enforces this and closes HEL-901's hole; switching each rule off turns its self-test cases red.
- *A bad update can be left out:* the how-to gives rerun, find, confirm, ignore, recreate.
- *Security updates on their own:* no group applies to them, and every new `ignore` rule uses `update-types`. The five
  `versions` rules that hide them are older, and the check allows no more.
- *Auto-merge unchanged:* no file under `.github/workflows` is in the diff.
- That GitHub accepts the file is still open until after the merge.

### The two open questions to the owner

Both are stated correctly and stay open. My measurement at 667x375 with draft plus notice: list 247 to 271 (24px), pills 275 to
315, nav from 307. Three details belong in the PR text:
1. A tap on the lowest 8px of "Discard" or "Save & run" lands on the navigation, and in places on a tab (Pipelines is one), so
   it can start to leave the page instead of saving.
2. No "Read a sample" can be fully visible in that state (24px of list, a taller button). It stays tappable and is never under a pill.
3. Without the notice, 62px of list remain at that size, and the cost notice fills them until the user scrolls.

These are detail on effect 2, not a broken criterion: the ticket is about 390 and the smallest width, and nothing is under a
pill there or here.

Evidence:
- /home/matt/Development/helio/.concertino/runs/HEL-2302/evidence/.concertino/scratch/HEL-2302/skeptic-final/probe.txt
- /home/matt/Development/helio/.concertino/runs/HEL-2302/evidence/.concertino/scratch/HEL-2302/skeptic-final/s390.png
- /home/matt/Development/helio/.concertino/runs/HEL-2302/evidence/.concertino/scratch/HEL-2302/skeptic-final/s320.png
- /home/matt/Development/helio/.concertino/runs/HEL-2302/evidence/.concertino/scratch/HEL-2302/skeptic-final/s667.png

### Verdict: CONFIRM

### Non-blocking notes
- PR text: also say that on phones the "wasn't updated automatically" and truncation notices now scroll with the list, that the
  sbt bundle is expected to be red at first, and that three minors (`@playwright/test`, `eslint-plugin-react-hooks`, `prettier`)
  and the listed majors are held back.
- PR text: name `hel1582` AC3 as the survivor, not `hel1631` (evaluation-3.md showed that `hel1631` can't fail this way).
- `bundle-dependabot-updates/changed-files.md` says 36 self-test cases; there are 39. HEL-2302's proposal lists
  `frontend/jest.config.cjs` under Impact; it is unchanged.
- At archive, correct the live specs that still say "floating", as evaluation-3.md lists.
