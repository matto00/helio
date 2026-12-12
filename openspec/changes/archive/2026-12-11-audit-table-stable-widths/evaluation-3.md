## Evaluation Report — Cycle 3 (evaluation-3.md)

Reviewed HEAD c2b3d1ea5e624d02bf50ce181eafe93520e47efe. The new commits since PR #1432 are:
- 8a77c0a0e: the HEL-866 red run;
- 67be6d7fc: the id hover rule;
- c2b3d1ea5: the task wording.

I also re-checked the column rebalance that landed after my cycle-2 PASS (inside squash 535c5f6b2): 54rem minimum width,
columns at 17 / 32 / 14 / 10 / 27 %.

### Phase 1: Spec Review — PASS

- The acceptance criteria still hold on the final CSS: widths are stable, the long id never wraps at 390 px, and both
  themes behave the same.
- C1 is honored, with no audit_events deletes.
- No exemption was added. `git diff origin/main...HEAD` touches nothing under `e2e/support/` (no `isExempt` change).
- `tabIndex={0}` is kept on the id span (`AuditEventTable.tsx:38`).
- Task 3.5 matches the code.

### Phase 2: Code Review — FAIL (one blocking DESIGN.md [mechanical] finding, CR1)

**Gates.** All are my own fresh runs in WORKTREE_PATH after `npm ci`, with no pipes.
- lint, format:check, typecheck, check:e2e-types, check:e2e-evidence-paths and check:e2e-user-cleanup are clean.
- `npm test`: root 130 / 1339 passed; frontend 1171 suites / 11952 tests passed.
- `npm --prefix frontend run build`: OK.

**Playwright on the final CSS** (lane DB exported, 7507/10414, 2 workers, one batch at a time):

| Spec(s) | Result | Notes |
| --- | --- | --- |
| `state-surface-contrast-guard-routes-dense` + `focus-presence-guard` | 20 passed | /settings dark and light both pass. pass=9 / fail=5, and the 5 failures are the pre-existing accent-swatch exemptions. CI had pass=8 / fail=6, so the id probe moved from fail to pass. |
| `state-surface-contrast-guard-narrow-390`, `-narrow-1100-768`, `-overlays-chrome` | 24 passed | Re-run on the final hover variant, which settles the executor's caveat. |
| hel2075 (light) + hel2047 | 6 passed | |
| hel2075 (dark) | 2 passed | |

hel2075 details:
- At 1280 px, all 11 sort states give identical widths [147.89, 278.39, 121.80, 87, 234.92], with 0 truncated ids.
- At 390 px: the long id is on 1 line; the scroll box is 864/340; the id is 660/252 before focus and 252/252 when
  focused.
- 0 When cells spill in the sans, serif and mono type styles.
- The smallest UUID slack is 36 px.

**Blocking finding, CR1: the id's hover wash is never visible, and the guard passes only because it measures against
the resting backdrop.**

The rule is in `frontend/src/features/audit/ui/AuditEventTable.css:125-135`. It sets
`.audit-event-table__id:hover { background: var(--app-surface-raised) }`. Hovering the id necessarily hovers its row,
and the row's own hover (`.audit-event-table__row:hover`) also paints `--app-surface-raised`.

I measured the computed styles in the running app with a private headless browser. The shared MCP browser was on
another lane's port 7509, so I did not touch it. Probe:
/home/matt/Development/helio/.concertino/runs/HEL-2075/evidence/.concertino/scratch/HEL-2075/eval3-hover-probe.cjs

| Theme | Row hovered (id not hovered) | Id hovered: id background | Id hovered: row background | Wash vs real backdrop |
| --- | --- | --- | --- | --- |
| light | row `rgb(255,255,255)`, id `transparent` | `rgb(255,255,255)` | `rgb(255,255,255)` | **1.00:1** |
| dark | row `rgb(35,32,25)`, id `transparent` | `rgb(35,32,25)` | `rgb(35,32,25)` | **1.00:1** |

Why the guard passes anyway:
- The HEL-866 guard reads the backdrop BEFORE forcing hover (`e2e/support/state-surface-contrast-guard/probe.ts`:
  `readBackdrop` runs ahead of the `hover` loop). It therefore compares the wash against the resting `--app-bg`
  (1.119 / 1.161), not against the hovered row the wash actually sits on.

Why this breaks the rule:
- DESIGN.md §3 (HEL-866, **[mechanical]**) says "use the row for the backdrop the state actually sits on". The real
  backdrop of a hovered id is `--app-surface-raised`, and the chosen rung is that same token.

What the user actually sees:
- The only visible hover change is the text stepping from `--app-text-muted` to `--app-text`. Screenshots:
  - /home/matt/Development/helio/.concertino/runs/HEL-2075/evidence/.concertino/scratch/HEL-2075/eval3-dark-row-hover.png
    and .../eval3-dark-id-hover.png are visually identical apart from that text step.
  - The light pair is the same: .../eval3-light-row-hover.png and .../eval3-light-id-hover.png.
- The rule's own comment admits this ("the row's own hover uses the same token, so the muted id text stepping up to
  `--app-text` is what reads as the id's own hover").
- So the background declaration exists to satisfy a measurement blind spot, not to convey state. This is the
  "gate cleared without fixing the defect" pattern.

The guard does not fight the row hover: the wash is simply invisible on top of it. The `--app-radius-sm` is invisible
for the same reason.

**Other checks:**
- Focus: `:focus-visible` still shows the `--app-focus-ring` outline, and the hover rule does not touch the outline.
- No console errors in either theme.
- File sizes are fine (CSS 146 lines).

### Phase 3: UI Review — FAIL (same finding, CR1; everything else passes)

- Widths, the no-wrap id, scrolling inside the box, keyboard reveal, sticky header and When fit were all re-proven by
  hel2075 in both themes on the final CSS.
- Every HEL-866 / focus-presence spec covering /settings and the narrow/overlay views passes in both themes.
- The hover affordance: what is visible is a text-colour step only. The background wash, which the rule and the
  guard's pass both rely on, measures 1.00:1 against its real backdrop in both themes (CR1).
- Non-blocking observation: since the 17% Action column, "Created dashboard" (the most common action) wraps to two
  lines at desktop (1440 px), so most rows are two lines tall. This is a layout judgment for the skeptic, not a
  mechanical failure; the ACs are met.

### Overall: FAIL

### Change Requests

1. **Make the id's hover state measurable against the backdrop it really sits on (a hovered row), or remove the
   decorative wash. Do not add an exemption.**
   - Location: `frontend/src/features/audit/ui/AuditEventTable.css:125-135`.
   - The real backdrop is `--app-surface-raised` in both themes (the row hover).
   - Option A: pick a rung that clears 1.10 against `--app-surface-raised` in both themes, theme-scoped if needed, the
     way DESIGN.md's intermediate-layer row is. Measure it rather than assume: in light, `--app-surface-strong` equals
     `--app-surface-raised` (`#fff`).
   - Option B: convey hover through a channel the guard treats as a legitimate non-background design (D4a), which the
     token guards allow. For example a `--app-border-strong` border or underline-style rule on a reserved transparent
     border, so the layout does not shift.
   - Either way, add a guard of your own to `e2e/hel2075-audit-table-stable-widths.spec.ts`:
     - hover the id;
     - read the id's computed background and its row's computed background while hovered;
     - assert a ratio of at least 1.10, or that the other channel changed.
   - Show that assertion red on the current rule, where both measure `rgb(255,255,255)` in light and
     `rgb(35,32,25)` in dark.
   - Keep the HEL-866 routes-dense and focus-presence specs green.
   - If the owner instead judges that a non-actionable reveal-on-focus span should carry no hover background at all,
     that is an exemption decision. The orchestrator must escalate it, not resolve it silently.

### Non-blocking Suggestions

- The guard blind spot itself (backdrop read at rest, so nested hovers on a hover-washed row pass trivially) is a
  HEL-866 guard defect beyond this ticket. Return it to the orchestrator as a follow-up candidate.
- "Created dashboard" wrapping at desktop width (Action 17%) is worth a skeptic look.

### Critical Path (final cycle)

This is cycle 3 of EXECUTION_CYCLES 3. The only blocking issue is CR1. The fix is a few lines of CSS plus one spec
assertion (red, then green), followed by a re-run of hel2075 (both themes), state-surface-contrast-guard-routes-dense
and focus-presence-guard.

Recommendation for the human: everything else on this branch is verified green on the final CSS. Either:
- allow one more fix round for CR1; or
- rule that a text-colour-only hover is acceptable for this non-actionable span. In that case the decorative
  `background`/`border-radius` lines should be removed and the HEL-866 guard needs a reviewed exemption, which is an
  owner decision under the no-exemption constraint.

### Evaluator housekeeping

- The throwaway user dc63403c-5361-443a-a195-a68a0ad44288 was deleted by exact id and email (`buildUserDeleteSql`,
  helio_hel2075). No audit rows were inserted directly.
- Servers were stopped with stop-servers.sh.
- The shared MCP browser was not touched, because it was on another lane's port 7509.
- No pipes were used on test runs. Nothing was committed or pushed.
- The worktree has only the untracked `skeptic-final-3.md` (not mine) and this report.
