## Skeptic Report — final gate (round 2, skeptic-final-2.md)

I reviewed HEAD 46a918198a6aaa31ddd2215b2318e98f8a482993. I resolved the review base live as
f9aafc47f890c1d615fb92e3d31f62ce626b7114. The worktree was clean.

### What I verified (with evidence)

**Diff.**
- The product changes are in `AuditEventTable.{tsx,css,test.tsx}`, the `DESIGN.md` list-table note and the guard
  `e2e/hel2075-audit-table-stable-widths.spec.ts`.
- The CSS uses `table-layout: fixed` and `width: max(100%, 54rem)`.
- The header widths are 17 / 32 / 14 / 10 / 27 %, which sum to 100.
- Each id is its own `title`d `tabIndex=0` span: nowrap and ellipsis by default, un-clipped on `:focus`, with
  `--app-focus-ring` on `:focus-visible`.
- Only existing tokens are used.

**Gates.** I ran these fresh after `nice -n 19 npm ci`.
- Audit jest: 5 suites and 39 tests passed.
- Frontend `lint`, `typecheck` and `format:check` are clean, and Prettier is clean on the e2e spec and `DESIGN.md`.
- On lane DB helio_hel2075, ports 7507/10414, 2 workers:
  - `hel2075`, light: 2/2 passed.
  - `hel2075` + `hel2047`, dark: 6/6 passed.

**AC1 (widths stable across every sort key and direction).** Met.
- The guard logs identical header widths `[147.89, 278.39, 121.80, 87, 234.92]` for all 11 sort states, in both themes.
- In the running app, my own user had 69 events, including the long-text rows ("Disabled two-factor
  authentication", `personal_access_token_extended`, PAT token ids). I sorted by Action and by Source.
  - The widths were the same, and 0 cells spilled.
- I flipped the type style to sans, serif and mono at 1280.
  - The widths were the same in all three.
  - No 36-character UUID was truncated.
  - 0 cells spilled.
  - The smallest When slack was 67 px under sans and serif, and 26 px under mono.

**AC2 (long id at 390 px).** Met, in dark with mono, the hardest case.
- The 110-character id renders on 1 line. It is ellipsised: scrollWidth 660 against clientWidth 252.
- The scroll box measures sw 864 / cw 340, and the document scrollWidth is 390, so the page itself does not scroll
  sideways.
- I reached the id with real Tab presses (Action, Resource, ..., id). It un-clips to its full value with the orange
  focus ring.
- Its `title` holds the full 110 characters, and the full text is in the DOM.
- Screenshots:
  - /home/matt/Development/helio/.concertino/runs/HEL-2075/evidence/.concertino/scratch/HEL-2075/skeptic-final-2-dark-390-mono.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2075/evidence/.concertino/scratch/HEL-2075/skeptic-final-2-dark-390-mono-focused.png

**Round-1 CR1 (When must fit under every type style).** Resolved.
- I injected the widest timestamp, `12/31/2026, 12:58:58 PM`, into every When cell at 390 px with mono.
  - On the current CSS, 0 of 50 cells spill.
  - With an injected override back to 22 % When at 52rem, 50 of 50 spill (205 > 195).
  - Removing the override gives 0 again.
- The table's minimum width is 864 px, so 390 px is the worst case for every viewport.

**Round-1 CR2 (guard pins it).** Resolved, and the red run is genuine.
- Commit 0e7f79a1f adds only the spec lines and `red-run-cr-mono-when-spill.txt`. At that commit the CSS is still
  `max(100%, 52rem)` with 22 % When (`git show 0e7f79a1f:...css`).
- The red .txt records measured numbers (mono: 50 cells, 196 > 183), not a timeout.
- `git diff 0e7f79a1f HEAD -- e2e` is empty, so no assertion was weakened after the red run.
- The guard also now asserts at least 32 px of UUID headroom. The guard measured 36 px, which answers last round's
  zero-headroom note.
- I accept the earlier mutation runs (fixed to auto turns the widths test red; nowrap to normal on the id turns the
  line-count test red), and I reproduced the When mutation independently as described above.

**AC3 (both themes, DESIGN.md).** Met.
- Light at 1280 and dark at 390 are consistent: hairline frame, sticky eyebrow header, muted mono ids, row rules.
- The DESIGN.md note sits in the list-table section and matches what was built.

**Executor's trade-off: "Created dashboard" wraps at desktop.** Acceptable.
- Every row whose resource has an id is already two lines tall (type plus id line), so the wrap does not add row
  height: rows measured 52 or 53 px either way.
- The extra width is spent on When, which needs about 220 px at the 864 px minimum under mono. It cannot shrink
  without bringing CR1 back.
- The longest word in any action label, "authentication", is 117.6 px in mono against a content width of 124, so
  `overflow-wrap: anywhere` never breaks a word in the middle.
- Screenshots:
  - /home/matt/Development/helio/.concertino/runs/HEL-2075/evidence/.concertino/scratch/HEL-2075/skeptic-final-2-light-1280-sans.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2075/evidence/.concertino/scratch/HEL-2075/skeptic-final-2-light-1280-source-asc.png

**C1 (audit_events is append-only).** Honoured.
- I inserted 13 audit rows for my probe user 7150adfa-... and deleted none of them.
- I deleted the user by exact id and email via `buildUserDeleteSql` on helio_hel2075. The user count afterwards is 0.

**Cleanup.**
- I changed the theme and type style only as DOM attributes. Nothing was persisted: localStorage `helio-theme` is still
  `light`, and I restored both attributes.
- I stopped the servers with `stop-servers.sh`.
- The shared browser is left on about:blank.

### Verdict: CONFIRM

### Non-blocking notes
- At desktop under sans, When has about 67 px of unused width while Action wraps "Disabled two-factor authentication"
  onto 3 lines. This is the price of fixed percentages that must also fit mono. A future pass could give When a
  `ch`-based width so the column follows the active font.
- Focusing a long id makes its row taller (the id wraps inside its own cell). Only the height changes; the column
  widths do not, so this is acceptable.
- An Actor token id is always ellipsised. Design D3 accepts this, and the full value is reachable.
