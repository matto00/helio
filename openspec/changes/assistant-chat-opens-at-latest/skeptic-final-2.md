## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD `c103ff2c7d95a5dfa3fbe93d9c83425cb56be6b0`. I resolved the review base live with `resolve-review-base.sh`: `4abc5f5d4882bf5a8891d3032ea9e346cbf1aacf`. `git status` was clean at review time.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=... branch=bug/assistant-chat-opens-at-latest/HEL-2039`.
- **Diff since round 1:** commit `e42c8d855` touches only the e2e spec, the unit test file, `verification.md` and the round-1 report. The merge of `origin/main` (`c103ff2c7`) touches no `frontend/` or `e2e/` file (`git diff --stat 6f181f315 c103ff2c7 -- frontend e2e` lists only the two test files). The production code (`useStickToBottom.ts`, 131 lines, and the `ActiveConversationPanel.tsx` change) is unchanged from what round 1 verified. I re-read both: the hook is keyed on the loaded id, the anchor scroll effect is gone, and the container is chosen by computed style.
- **Round-1 CR1 (phone cases labelled GUARD with a real mutation):** done. `e2e/hel2039-chat-opens-at-latest.spec.ts:207-210`: the titles are `GUARD phone <w> <theme>`, and the mutation is named: `.app-content { padding-bottom: 0 }`. **I ran that mutation myself** in the live app at 375 light (style injected, then scrolled to the end): Send bottom edge 771 against nav top 744, and `elementFromPoint` at the Send centre = `NAV.bottom-nav`. That is the HEL-785 symptom, so the guard can fail. Screenshot: `/home/matt/Development/helio/.concertino/runs/HEL-2039/evidence/.concertino/scratch/HEL-2039/skeptic2/light-375-mutation-padding0.png`. The executor's correction holds: a rest target that stops short of the true end leaves Send higher, so it does not turn this guard red. That makes the padding mutation the right one.
- **Round-1 CR2 (null-key unit test):** done. `useStickToBottom.test.ts:113` is now titled GUARD and names the mutation "scroll to the end on attach regardless of key". **I ran it myself** in a detached scratch worktree at HEAD (`git worktree add --detach`, `npm ci`, a one-line edit adding `scrollToEnd(state)` at the end of `attach`). The result was 1 failed / 10 passed, and the one failure was exactly `GUARD: does nothing while no conversation is loaded (null key)`. I removed the scratch worktree afterwards.
- **Round-1 note (same-id reload unit test):** added at `useStickToBottom.test.ts:119`, titled GUARD with the mutation "re-pin on every key change". **I ran it myself:** changing `openKey !== null && state.openedKey !== openKey` to `openKey !== null` gave 1 failed / 10 passed, and the failure was exactly this test. The test also passes on a do-nothing hook (`scrollTop` stays 300), so the GUARD label is accurate.
- **Round-1 note (phone switch e2e):** added at `e2e/...spec.ts:183` (375x812, switched through the "Switch assistant" sheet, plus the Send hit-test). `verification.md` says it is red on the pre-fix code. **I did not re-run main**: the lane constraints forbid copying `scripts/concertino/` into another checkout to start servers from it. The claim follows from the same mechanism as the desktop equal-length switch, which is recorded red in `red-e2e.txt`, and `probe.md` measured `scrollTop` 0 after a switch on main. AC1's C1 proof does not depend on it: the desktop switch case is the red proof, and this case adds phone regression cover.
- **Gates, re-run fresh by me:**
  - `npm ci` was clean.
  - jest `src/features/assistant src/app` (3 workers, `nice -n 19`): **59 suites, 507 tests passed**. That is one more than round 1, the new same-id case.
  - `npm run lint` reported no findings, `npm --prefix frontend run typecheck` was clean, and `npm run format:check` printed "All matched files use Prettier code style!".
  - File sizes: `ActiveConversationPanel.tsx` 285 lines, spec 226, hook 131, support 178, unit test 209. All are under ~400.
- **e2e on my own lane servers:** started with `start-servers.sh` and `DATABASE_URL` for `helio_hel2039` exported in the same command, then `assert-phase servers` printed PASS. The listener PIDs 3605226 and 3605507 started at 06:08, with their cwd in this worktree. I ran `hel2039-chat-opens-at-latest.spec.ts` plus `hel2038-converse-cutoff-recovery.spec.ts` with `--workers=2 --retries=0`: **13 passed**, and teardown deleted 13 users.
- **Independent rendered-geometry measurement** with my own scratch harness. Conversation reads were stubbed, and converse was held and then fulfilled in the browser, so no model call was made. I measured light and dark at 1280x800, 375x812 and 430x932; `data-theme` was asserted for each. Raw data: `/home/matt/Development/helio/.concertino/runs/HEL-2039/evidence/.concertino/scratch/HEL-2039/skeptic2/steps.ndjson`. In every width and theme:
  - Open (B) and equal-length switch to A: `distFromEnd` 0. The last message and the composer are inside `.app-content` and above the nav top. Desktop switches used the sidebar, phones used the header switcher sheet.
  - Phone Send: bottom edge 703 against nav top 744 at 375, and 823 against 864 at 430. `elementFromPoint` at its centre is the Send button in both themes.
  - New turn while scrolled up (`scrollTop` 800): `scrollTop` was 800 before and after the reply arrived.
  - New turn at the bottom: the long reply and the composer are in view, `distFromEnd` 0.
  - Console: one 401 per run, from `GET /api/auth/me` during the logged-out login step (it falls between my `login-start` and `login-done` markers). There were 0 console errors after login.
- **Visual judgment:** I read `dark-375-switch-A`, `light-375-switch-A`, `dark-1280-switch-A`, `light-430-newturn-bottom` (persisted under `.../skeptic2/`). The rest position shows the proposal card, the composer and Send, then the panel card's bottom edge, all clear of the floating nav. Nothing is clipped. Light and dark render the same layout. The change has no CSS and adds no new UI, so token use, spacing and parity with sibling screens are unaffected.
- **AC trace:**
  - **AC1** (open/switch, desktop and phone): met. The desktop open case is a GUARD, the desktop equal-length switch is the red proof, and the phone switch case is now also in the spec. I also measured it by hand.
  - **AC2** (late growth): met. A synthetic-growth e2e covers it, red on main and labelled synthetic. The probe found no real late-growth source.
  - **AC3** (new turn only when near the bottom): met. The scrolled-up case runs a held, stubbed converse round trip and is red on main (a 3339 px jump). The at-bottom case is a GUARD.
  - **AC4** (phone Send above the nav at 375/430, both themes): met. The cases are GUARDs because it already held on main through HEL-1605, and their mutation is now shown to fail them. The fix targets the rest position and leaves the token alone.
  - **AC5** (e2e long conversation, last message in view): met.
- **C1 labelling:** every case green on main now carries GUARD and a named mutation, in both test files. I confirmed three of those mutations myself (CR1, CR2, same-id), and the rest were confirmed in round 1 or recorded in `verification.md`.
- **Gate defect (CON-160 mtime clause):** none. No evidence here relies on mtime ordering.

### Verdict: CONFIRM

### Non-blocking notes

- `red-e2e.txt` is still a condensed summary, not raw runner output. The red run of the new phone switch case exists only as prose in `verification.md`.
- The change dir has only `evaluation-1.md`. Cycle 2 changed only tests and docs, so this is not blocking, but no evaluator report covers HEAD.
- Housekeeping: my first harness run called `registerUser` without the registry globalSetup, which left 6 unrecorded users. I deleted them by exact id (`deleteUsersAndFolders`, list in `/home/matt/Development/helio/.concertino/scratch/HEL-2039/skeptic2/orphans.txt`) and confirmed 0 `hel2039sk2%` users remain in `helio_hel2039`.
