## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 8774fe15e6ee7a8db06ec5dc82d0b065618d437e. The worktree is clean apart from the untracked change dir.

Artifacts read: ticket.md, driver-brief.md, proposal.md, design.md, tasks.md, workflow-state.md and skeptic-design-1.md. Every claim below was checked against the live tree with `git grep` and `grep`/`sed` on the files.

### What I verified (with evidence)

- **Round-1 CR1 (non-jest reader list): fixed in design.md, NOT in proposal.md or tasks.md.**
  - In design.md, D3 now has three dispositions: R1 (jest text reader), R2 (walk) and R3 (comment or label only).
  - R3 lists `fallback-metrics.py`, `pwa-assets.config.ts` and the e2e support files and specs as comment-only. The design also adds an explicit "Forbidden: adding an import resolver ... to a file that does not read a stylesheet by path".
  - I re-ran `git grep -nE "(theme|App|DataGrid)\.css"` over frontend, scripts, e2e, .github, package.json and .husky, with comments and imports filtered out. No non-jest code reads any of the three stylesheets by path:
    - The e2e hit is `hel1735-feature-hover.ts:78`, a `rule:` label.
    - `check-tokens.mjs:149-173` is a `*.css` walk.
    - `check-tokens.selftest.mjs:182` uses an in-memory fixture name.
  - So design D3 is correct. But two artifacts still say the opposite (Change Request 1):
    - `proposal.md:15-17` says "repoint every reader of them (jest guards, e2e support probes, root scripts, build config)".
    - `tasks.md` Standing Constraint C4 says "non-jest readers (scripts, e2e support, Python, PWA config) are repointed with proof red".
- **Round-1 CR2 (jest readers and the split-test collision): addressed.**
  - D3 R1 enumerates the jest readers. The C8 collision rule names the single permitted body edit, gives the count (8 + 3 + 1 = 12), fixes the order of work (D7: the stylesheet commit lands before the test split), and defines the D6(b) base side and `r1-substitutions.txt`.
  - I verified the three split files' counts:
    - `DataGrid.test.tsx` has 8 `readFileSync(join(__dirname, "DataGrid.css"), "utf8")` sites.
    - `focusRingTokenGuard.css.test.ts` reads at :64, :72 and :840.
    - `tokenContrastGuard.css.test.ts` reads at :161.
  - That totals 12, which is correct.
  - For four non-split readers, the list cites declaration lines rather than read sites (Change Request 2).
- **Round-1 CR3 (path-keyed exclusion): addressed.** The rule now covers equality, `endsWith`, `includes`, lists and regexes.
  - `accentTextSourceSyncGuard.css.test.ts:78` (`full !== THEME_CSS_PATH`) is named, with a plant/ignore/collect red proof.
  - The self-test at :324-344 is covered by R1.
  - I grepped the other CSS walks: accentTextClosureGuard, elevationTokenGuard, focusRingTokenGuard :257, motionTokenGuard, reducedMotionScopeGuard and sharedHoverGating. None excludes or includes the three paths by name. reducedMotionScopeGuard excludes only `landing/`.
  - The file-keyed exception entries (`elevationTokenGuard.css.test.ts:191/198/205` for `shared/ui/DataGrid.css`, `focusRingTokenGuard.css.test.ts:242` for `app/App.css`) fall under the "Allowlist / exception pins" rule.
- **StrictMode / MobileNavSheet: sound.** I re-mapped `MobileNavSheet.tsx` and found:
  - hooks at :110-142;
  - effects at :152, :182, :200, :217, :243 and :256;
  - the only `.current` writes inside effects or handlers (:202, :210, :249, :258, :284-297);
  - the early `if (!open) return null` at :272, with the pointer handlers after it.
  - The design's ruling (contiguous K2 only, handlers stay in the component, interlock map, a committed StrictMode guard red on a split-ref or reordered-effect mutation) can prove ordering and shared state.
  - The K3 render-time side-effect ban and the D6(e4) StrictMode DOM probe carry 3c's evaluation-3 lesson forward correctly.
- **`readCssWithImports` semantics:** `frontend/src/test/readCssWithImports.ts` replaces each `@import "./x.css";` line with the part's text, in order.
  - The `:root[data-theme=...]` block regexes (`\n\}`) in the theme guards therefore still match, as long as no block is cut. D3's cut rule forbids that.
  - The stylesheets have no `@charset`/`@layer`/`@import` at base (grep: zero hits), so an import-only entry is valid CSS.
- **Facades / mocks / session guard / scope:** re-confirmed as in round 1. Nothing in round 2 regressed them.

### Verdict: REFUTE

The design is now sound. It fixes all three round-1 defects. But round 1's CR1 asked to remove the instruction that makes a literal executor add resolvers to code that reads nothing. That instruction still stands as a binding Standing Constraint in tasks.md (C4) and in the proposal's What Changes. It directly contradicts design D3's "Forbidden" clause. The executor (sonnet) reads tasks.md's Standing Constraints as binding. Tasks contradicting design is a gate-level defect, and this is the same failure CR1 named. Both fixes below are artifact-text edits only, a few lines each.

### Change Requests

1. **Remove the stale non-jest repoint instruction from tasks.md and proposal.md, so both agree with design D3.**
   - `tasks.md` Standing Constraint [C4] currently reads "Name-pinned reads, lists and non-jest readers (scripts, e2e support, Python, PWA config) are repointed with proof red". Restate it as: R1 jest text readers repointed to `readCssWithImports` with a red proof; R2 walks unchanged with identical base/head output and a red proof; R3 comment/label-only hits recorded with no code change; no resolver or code change in any file that does not read a stylesheet by path (D3 Forbidden).
   - `proposal.md:15-17` currently reads "repoint every reader of them (jest guards, e2e support probes, root scripts, build config)". Change it to the same R1/R2/R3 statement.
   - Also check `tasks.md` 1.4's "base outputs of every non-jest stylesheet reader (D3)". Per D3 this is only the R2 walk `scripts/check-tokens.mjs`, so name it.
2. **Make D3's R1 site list cite read sites, not path declarations.** The executor substitutes at each read site, and one red proof per R1 reader is keyed to this list. The measured `readFileSync` sites at base:
   - `accentTextSourceSyncGuard.css.test.ts`: :102, :307, :313 and :325 (4 reads). :22 is the `THEME_CSS_PATH` declaration.
   - `themeParityGuard.css.test.ts`: :205 (:55 is the declaration).
   - `app/App.css.test.ts`: :5 (:4 is the declaration).
   - `theme/theme.css.test.ts`: :16 (:15 is the declaration).
   - `shell.css.test.ts` reads through its `read` wrapper at :4. That wrapper also reads the unsplit shell stylesheets, so note that the substitution inside the wrapper is a no-op for them (they have no `@import`).
   - The other entries are already correct.

### Non-blocking notes

- D3's `theme.css` paragraph says its `@font-face` blocks have relative `url(...)` paths. At base every `src:` is `local(...)` (grep `url(`: zero hits in theme.css). The claim is harmless, because D6(f)'s built-CSS compare covers it either way, but it should not be presented as a measured fact.
- The MobileNavSheet early return is at :272 and the handlers at :274-300, not "about :264-300". The design says "about", so this does not block.
- workflow-state.md's C8 text says the substitution is "normalised by parity". The design chose the other option round 1 allowed: parity runs against the post-stylesheet commit, plus `r1-substitutions.txt`. The orchestrator should align the wording; the design is unambiguous.

Reviewed head_sha: 8774fe15e6ee7a8db06ec5dc82d0b065618d437e
