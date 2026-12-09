## Evaluation Report: Cycle 3 (evaluation-3.md)

- **HEAD reviewed:** 34927f6c7b046401e71008be8a50d04bc5fe1322.
- **Base:** a4e28f65f (origin/main, resolved live).
- **Cycle-3 diff:** 4e40e100c..34927f6c7.
- **Ruling (owner, 2026-12-09, (a)):** the movement is the strip's height plus its one row gap, 135px at 375px and 143px at 1280px. The orchestrator recorded this ruling and quoted the jump to the owner as "about 135px".

### Phase 1: Spec Review: PASS

Issues: none.

**Cycle-2 CR 1 is resolved.** The text in all of these places now reads "rendered height plus the one row gap that comes with its grid row", once, and says nothing else moves:
- `specs/home-page/spec.md:4`: the requirement, with the 135/143px figures.
- `spec.md:18-20`: the scenario, renamed "...by the strip's footprint, once"; the THEN states height + gap within 1px.
- `spec.md:139`: the HEL-1665 "Timeline does not move on load" carve-out.
- The DESIGN.md Home bullet.
- The `KeyNumbersStrip.tsx` comment.
- The hel2030 spec's header comment and test title.
- `keynumbers-load-evidence.md`.

All of these agree with each other and with the spec's assertions: `expected = height + rowGap`, exactly two values per series, within 1px. They also agree with the fresh run below.

**Dots wording.** `opaque-painters.md:56` and the `App.canvas.css` comment now say Dots leave no flat hole but "can sit slightly off the page's dot grid". That matches what I observed in cycle 2 and no longer overstates it.

**tasks.md.**
- 4.6 is ticked and cites `ui-verification.md` (cycles 1 and 2).
- The 3.3 note now records that I verified grain and dots by screenshot in light and dark, and that Tonal is the accepted gap.
- Both are accurate. The cycle-1 table in `ui-verification.md` still reads "Hole remains" for Tonal, but the cycle-2 section below it reclassifies Tonal as accepted under ruling (b), so the document is consistent read in order.

**Committed files.**
- `evaluation-1.md`, `evaluation-2.md` and `ui-verification.md` are tracked at HEAD, byte-identical to what I wrote (`git diff --quiet HEAD` holds for each).
- No `ui-verification/` file is tracked (`git ls-files | grep ui-verification/` returns 0), and the screenshots stay untracked as intended. They are persisted under `.concertino/runs/HEL-2030/evidence/`.

C1 is unaffected: no story file was touched.

### Phase 2: Code Review: PASS

Issues: none.

**Scope.** The diff touches only comments and text:
- Comments in `App.canvas.css` and `KeyNumbersStrip.tsx`.
- A comment and the test title in `e2e/hel2030-home-key-numbers-load.spec.ts`.
- DESIGN.md and OpenSpec/markdown artifacts.

No selector, declaration, expression or assertion changed.

**Gates (fresh, at HEAD):**
- `npm run lint`: exit 0.
- `npm run format:check`: exit 0.
- `openspec validate audit-minor-redesign --strict`: valid.
- Targeted Jest: `App.canvas.test.ts`, which reads `App.canvas.css`, and the KeyNumbers tests ran 2 suites / 11 tests, all passing.

The full gate set passed at 4e40e100c in cycle 2, and this diff does not touch code, so I did not re-run it, as the coordinator allowed.

### Phase 3: UI Review: PASS

Issues: none.

I ran `e2e/hel2030-home-key-numbers-load.spec.ts` on a throwaway Postgres (Flyway V156), against my own servers on 7462/10369, with `DATABASE_URL`/`DB_USER`/`DB_PASSWORD` exported in the same command and 1 worker. **8 passed.**

| Width | Timeline | Shelf | Strip + gap |
| --- | --- | --- | --- |
| 375 (light, dark) | 455.8 -> 590.8 | 146 -> 281 | 111 + 24 = 135 |
| 1280 (light, dark) | 393 -> 536 | 159 -> 302 | 111 + 32 = 143 |

For accounts with no key numbers, all 4 cases showed 0px.

Afterwards I stopped the servers with `stop-servers.sh` and stopped and deleted the database.

### Overall: PASS

### Non-blocking Suggestions
- `KeyNumbersStrip.tsx:17` and `keynumbers-load-evidence.md:4` now have lines longer than the 120-column wrap used around them. Prettier does not reflow comments, and lint and format both pass. Re-wrap them if the file is touched again.
- Carry the Tonal known gap and its follow-up into the PR body (ruling (b)). Tasks 4.7 and 4.9 are still open for the orchestrator.
