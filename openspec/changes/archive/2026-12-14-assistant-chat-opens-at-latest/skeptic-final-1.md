## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `6f181f3158f4cec4482a8b3582d11636e9ac963a`; review base resolved live by `resolve-review-base.sh` = `8fb38903e471c6254552b6f8c45303e92c06ca93`.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ... branch=bug/assistant-chat-opens-at-latest/HEL-2039`.
- **Diff read in full:** the new `useStickToBottom.ts` (131 lines), the `ActiveConversationPanel.tsx` change (old anchor div and `[effectiveId, transcriptLength]` `scrollIntoView` effect removed; the hook is keyed on the loaded id, `status === "succeeded" && data.id === effectiveId`), the unit tests, the e2e spec and its support file. The code matches design D2 and D7. Container selection uses computed style, the unpin rule is "moved up with no shrink and more than 96 px from the end", a same-id reload does not re-pin, and cleanup runs on unmount. The conversation list is in the app sidebar, outside `.app-content` (`ChatPage.tsx:98-106`), so the container's true end is the panel's end plus padding.
- **Root cause recorded:** `probe.md` names it: the scroll fires on the `effectiveId` change while the spinner shows, and never re-fires for a conversation of equal length. The mechanism matches the removed code.
- **Gates, run fresh by me:** `npm ci` (clean); jest `src/features/assistant src/app` (3 workers, nice 19): **59 suites, 506 tests passed**; `npm run lint` exit 0; `npm --prefix frontend run typecheck` clean; `npm run format:check` "All matched files use Prettier code style!".
- **e2e at HEAD on my own lane servers** (`start-servers.sh` with the lane DB in the same command, then `assert-phase servers` PASS; I checked that the processes' cwd is this worktree). I ran `hel2039-chat-opens-at-latest.spec.ts` and `hel2038-converse-cutoff-recovery.spec.ts` with 2 workers and `--retries=0`: **12 passed**, teardown deleted 12 users. The hel665/hel666 specs are quarantined in `playwright.config.ts:95-100`, as claimed.
- **Independent rendered-geometry measurement** with my own harness (stubbed reads; converse held and then fulfilled in the browser, so 0 requests reached the backend). Light and dark at 1280x800, 375x812 and 430x932. Console errors: none. Raw data (persisted): `/home/matt/Development/helio/.concertino/runs/HEL-2039/evidence/.concertino/scratch/HEL-2039/skeptic1/steps.ndjson`.
  - Open, equal-length switch A then B (sidebar on desktop, header switcher on phone): `distFromEnd` 0, last message and composer in view, every width and theme.
  - Phone Send button: bottom edge 703 vs nav top 744 at 375; 823 vs 864 at 430. `elementFromPoint` at its centre is the Send button, in both themes.
  - Late growth (600 px synthetic, inside the panel root): the page follows (`distFromEnd` 0, composer in view). Removing it again leaves the page at the end.
  - New turn while scrolled up (`scrollTop` 800): unchanged, 800 to 800, at every width and theme.
  - New turn at the bottom: in-flight state and the long reply are both in view, `distFromEnd` 0.
  - Quick launcher (`dialog[open] .ui-modal__body`): opens at `distFromEnd` 0 with the composer and Send clear of the nav. A scrolled-up new turn inside the launcher leaves `scrollTop` 400 to 400.
- **Visual judgment** (screenshots read: `light-375-launcher`, `dark-375-switch-A`, `dark-1280-newturn-bottom`, `light-430-newturn-up`, in `/home/matt/Development/helio/.concertino/scratch/HEL-2039/skeptic1/`). The rest position shows the card's bottom border, composer and Send above the floating nav, with no clipping. There is no CSS change and no off-pattern UI; light and dark match.
- **AC trace:**
  - AC1 (open/switch, desktop and phone): met. The proof is the desktop equal-length switch e2e, red on main. The phone switch I measured by hand.
  - AC2 (late growth): met. Proven by the synthetic-growth e2e, red on main and labelled synthetic. The probe found no real late-growth source.
  - AC3 (new turn): met. The scrolled-up case goes through a held, stubbed converse round trip and is red on main (a 3339 px jump in `red-e2e.txt`).
  - AC4 (phone Send above the nav): met, and already met on main, so those cases are guards.
  - AC5 (e2e long conversation): met.
- **Red evidence:** `red-e2e.txt` and `red-jest.txt` are summaries, not raw runner output. I did not re-run main. The three e2e reds follow directly from the removed code: an unconditional scroll on a `transcriptLength` change, no re-fire for equal length, and no observer. The jest reds are self-evident, because a do-nothing hook leaves `scrollTop` at 0 where the tests expect 4300 and so on.

### Verdict: REFUTE

The behaviour is correct, and I confirmed it in the running app. What fails is standing constraint **[C1]**, together with design D5, which require every green-on-main case to be **labelled a guard in the spec**, with the mutation that turns it red. Two test files claim this labelling and do not have it, and evaluation-1 certified it ("Every green-on-main case is labelled GUARD with its mutation, in the e2e titles"), which is false.

### Change Requests

1. `e2e/hel2039-chat-opens-at-latest.spec.ts:188`: the four phone cases (375/430 x light/dark) are green on main. `probe.md` and `red-e2e.txt` record them as GUARD, but their test titles do not say GUARD and do not name a mutation. That contradicts this spec's own header (`:22-23`: "A case green on main is labelled GUARD in its title ... the mutation that turns it red is named in the case"), D5 ("labelled a guard in the spec and in probe.md, with what would make it red") and C1. Prefix the title with `GUARD` and name a concrete mutation that turns it red. One example: a rest target that ends `--bottom-nav-height` short of the true end, so Send sits under the nav. Run that mutation once and record the red in `verification.md`.
2. `frontend/src/features/assistant/hooks/useStickToBottom.test.ts:113`: "does nothing while no conversation is loaded (null key)" passes against the do-nothing stub (`red-jest.txt` lists it as passing), but it is not named GUARD. The file header (`:7`) says "Tests named "GUARD" pass against a do-nothing hook", which is false for this test. Label it GUARD and name a mutation that actually turns it red. Note that dropping the `openKey !== null` check does **not**: with `openedKey` starting at `null`, the `state.openedKey !== openKey` check already skips a null key. A mutation that does is "scroll to the end on attach regardless of key". Record that mutation's red run in `verification.md`.

### Non-blocking notes

- AC1 says "desktop and phone", but the only e2e switch case is desktop. My manual phone measurements pass. Adding a phone switch case to the spec would put AC1-on-phone under regression cover.
- D7's same-id reload rule (a reload neither re-pins nor scrolls) has no unit test. A short test would pin it: unpinned reader, key `a` then `null` then `a`, growth, `scrollTop` unchanged.
- `red-e2e.txt` is a condensed summary. Raw runner output would be stronger C12 evidence (the evaluator noted the same).
- Gate defect: none found under the CON-160 mtime clause. No mtime-ordering evidence is relied on here.
