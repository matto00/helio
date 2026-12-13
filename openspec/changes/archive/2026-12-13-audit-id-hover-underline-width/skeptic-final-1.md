## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `fec63072e406b42e12bd196d4da6d2fdd7dad11b`. Review base resolved live with `resolve-review-base.sh` (main/origin): `112445887288de4e2ef3f4d7ae35e851ed9a0336`. Spawn-cwd guard: `READY`.

### What I verified (with evidence)

**Diff.** Four product/documentation files change:
- `frontend/src/features/audit/ui/AuditEventTable.css:130-136`: `.audit-event-table__id` gets `width: fit-content; max-width: 100%`, with a HEL-2100 comment. The base rule at `:114-123` is `display: block` with nowrap, hidden overflow and an ellipsis, so `width` applies and the ellipsis still works.
- `e2e/hel2075-audit-table-stable-widths.spec.ts`: a new helper, `assertIdUnderlineWidth`, is called at 1280 and 390 px. The 390 px headroom probe is re-based onto the cell's content width. The file is 357 lines, under the ~400-line limit.
- `DESIGN.md:861-867`: the truncated-value note now describes the hover underline.
- `openspec/changes/archive/2026-12-11-audit-table-stable-widths/tasks.md`: adds a note under task 3.5.

**AC1: the underline is only as wide as the visible text. Met.**
- I ran the full spec myself at HEAD on lane ports 7532/10439 with lane DB `helio_hel2100`, using 2 workers:
  - Light: `2 passed (18.5s)`.
  - Dark (`HEL2075_THEME=dark`): `2 passed (15.9s)`.
  - Both runs log every UUID as `{"box":216,"text":216}` at 1280 and 390 px.
  - The long-id cell measures `{"box":254.39,"content":254,"sw":660,"cw":254}` at 1280 px and `{"box":252.47,"content":252,"sw":660,"cw":252}` at 390 px.
- In the running app I hovered a UUID at 390 px in the light theme. The hovered span is `box 216 == textW 216`, with border `rgba(33, 29, 25, 0.2)` and colour `--app-text`. The dark-theme spec log shows border `rgba(242, 239, 233, 0.18)` and height 14 -> 14, so nothing shifts.

**AC2: ellipsis and focus reveal hold at 390 and 1280 px in both themes. Met.**
- The spec runs above pass in both themes.
- Running app, 390 px, dark theme:
  - Before focus the long id is `sw 660 > cw 252`, ellipsised. Screenshot: `/home/matt/Development/helio/.concertino/runs/HEL-2100/evidence/.concertino/scratch/HEL-2100/skeptic-390-dark-unfocused.png`.
  - On focus it is `sw 252 == cw 252` with height 40, so the full value wraps inside its cell. It keeps `tabIndex 0` and a 110-character `title`. Screenshot: `/home/matt/Development/helio/.concertino/runs/HEL-2100/evidence/.concertino/scratch/HEL-2100/skeptic-390-dark-focused.png`.
- Running app, 390 px, light theme: before focus `{sw 660, cw 252}`; on focus `{sw 252, cw 252, h 40}`.
- No console errors.

**AC3: DESIGN.md describes the hover underline. Met.** `DESIGN.md:861-867` covers the transparent border reserved at rest, the `--app-border-strong` colour on hover with the text stepping up to `--app-text`, why a background wash cannot be used, and `width: fit-content; max-width: 100%` with the ellipsis kept.

**AC4: a note under the archived HEL-2075 task 3.5. Met.** The archive's `tasks.md` has a new indented note under 3.5. It says the wash was dropped (1.00:1 against the hovered row) and that 3.6 replaced it.

**Red-first and mutation, verified independently.** The red-run `.txt` is a hand-written summary, so I did not rely on it.
- The red-guard commit `6b01530af` contains only the spec (and `.openspec.yaml`). The CSS fix arrives in the next commit, `2fdc5486c`, so the order is test before fix.
- In the running app (1280 px, light) I ran the spec helper's exact logic under three CSS states, injected as a temporary style element and removed afterwards. No file was changed.

| CSS state | UUID box vs text | UUIDs over the 1 px tolerance | Long id cell | Helper result |
|---|---|---|---|---|
| HEAD | 216 vs 216 | 0 of 9 | capped at the cell | passes |
| Pre-fix (`width:auto; max-width:none`) | 254.39 vs 216 | 9 of 9 | `{box 254.39, content 254, sw 660, cw 254}` | UUID assertion fails, which is the claimed red |
| Mutation (no `max-width`) | 216 vs 216 | 0 | `{box 660, content 254, sw 660, cw 660}` | cap/ellipsis check fails, as the mutation evidence claims |
| Restored | identical to HEAD | | | |

- The guard is therefore red on the old CSS and catches the `max-width` mutation. The 38.39 px overshoot matches the ticket's "about 38 px".

**Gates (fresh, changed files).**
- `npx prettier --check` on DESIGN.md, the spec, the CSS, the archive `tasks.md` and the change dir: `All matched files use Prettier code style!`, exit 0.
- `npx eslint --max-warnings 0` on the spec: exit 0.
- The spec delta's `MODIFIED` header matches `openspec/specs/audit-events-ui/spec.md:60`.

**Design judgment.** The underline is a hairline in token colours and now ends exactly at the text: see `/home/matt/Development/helio/.concertino/runs/HEL-2100/evidence/.concertino/scratch/HEL-2100/skeptic-390-light-hover.png` and `/home/matt/Development/helio/.concertino/runs/HEL-2100/evidence/.concertino/scratch/HEL-2100/skeptic-1280-light-hover-row.png`. That is more polished than a column-wide rule. Light and dark behave the same way. Nothing is hardcoded and no new tokens or components were added.

**Cleanup.**
- My throwaway user `9abbbce0-f0de-4751-9cfc-e3303f2e5ced` was deleted by exact id with `buildUserDeleteSql`; a follow-up count returned 0.
- The seeded audit rows are orphaned, as the spec's own seed rows are, because the table is append-only.
- Servers stopped with `stop-servers.sh` (`STOPPED ports=7532,10439`). The shared browser was left on `about:blank`.

### Verdict: CONFIRM

### Non-blocking notes
- `DESIGN.md:863` is about 117 characters while the rest of the paragraph wraps near 80 (the evaluator noted this too). Prettier accepts it.
- At 390 px the focused long id's focus ring is clipped on its right edge by the table's horizontal scroll box (see the dark-theme focused screenshot). The span was already cell-wide before this change, so this is not a regression from HEL-2100.
- No evidence here relies on mtime ordering.
