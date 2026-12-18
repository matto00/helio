## Evaluation Report — Cycle 2 (evaluation-2.md)

- Reviewed HEAD: 0169ccf20891896a5f54ce85285ddf672817a8a0.
- Review base (resolved live by `resolve-review-base.sh`): 4f6e98b312a8ecfc7d91b72570c7c8554dda783c.
- New since cycle 1: ce08e9dfd (story-block and resting-state checks, red evidence, opt-out removed) and 0169ccf20
  (retitle, pointer park, recapture, artifacts).
- The ruling on escalation HEL-1591-1797558811108-37f1a6 was retitle-news-replica-panel.

### Phase 1: Spec Review — PASS
Issues: none.

**Ruling applied (D7c).** `steps/build-replicas.mjs` now titles the news summary panel "The story in brief". It takes a
third pick element; the fixture JSON is untouched and the new title is generic.
- `lib/shell.mjs` no longer sets `helio.storyPanels`. `git diff d999409c1..HEAD` shows the line removed.
- `assertDashboard` refuses a board with any `.story-card` or with other than 4 `.panel-grid-card` items. The
  `.story-card` class is real on both grid surfaces: `StoryPanelCard.tsx:229` and `PublicStoryCard.tsx:186`.
- Red evidence is committed in `evidence/red-story-block-and-hover-checks.txt`. With the shared title the check
  reports "3 panels, expected 4; 1 story block(s)". With the new title it reports "story blocks = 0". That harness's
  second refusal is a tab-strip mismatch, because the harness creates only the news board; this is expected.

**Change request 2 (artifacts) is done.**
- design.md D5 now describes the fixed region, the 16x16 gutter with the reason for it, and T=75 / F=0.05 with their
  inputs. It also lists my measured blind spots.
- D7c and D7d were added.
- proposal.md "Impact" now names the `.hot` CSS change.
- README updated. Tasks 4.1-4.6 added and checked.

**Change request 3 (hover controls) is done, root-caused (D7d).** The cause is the banner's Dismiss button: it sits
where the top-right panel lands after the banner collapses.
- The action row is revealed by `:hover`/`:focus-within` with an opacity transition (`PanelGrid.cardChrome.css:202-226`).
  `assertResting` reads exactly that: the computed opacity of `.panel-grid-card__actions` must be "0", and no card may
  match `:focus-within`.
- The red evidence shows the check refusing with the pointer on the Dismiss spot and again right after the move. It
  accepts after 1500 ms.
- Nothing is hidden with CSS.

**AC1 (v3 shell, pipeline only, no hand edits) is met.** I viewed all 12 new captures and og.jpg:
- Each shows rail, context list and six tabs.
- No panel shows hover controls, and no story block appears.
- The news board shows "Meta AI Models" next to "The story in brief" in both themes.
- The orange dot in the context list is the app's existing active-dashboard marker; it was present before v3 too.

No hand edits:
- capture-run.txt logs 12 identical measurements, and they equal `rects.json`. rects.json is unchanged since d999409c1
  (`git diff --quiet`).
- File mtimes (not content-authenticating, stated as such): 18:07:03 to 18:11:58, about 27 s apart in the log's case
  and theme order. og.jpg at 18:11:59.02, capture-run.txt at 18:11:59.36, and the commit at 18:28:17.
- The worktree is clean.
- The pixel check passes on these bytes and fails on the wrong rects (Phase 2). That is the content-level
  corroboration.

**AC2 and AC3 are met.**
- Byte delta verified with `git cat-file -s` over the 12 shots plus og.jpg: 2547240 to 2567360 bytes, **+20120**,
  matching `byte-delta.md`.

**Constraints.**
- C1 is honoured: the pixel check reads the committed JPEGs from disk.
- C2 is honoured: the hotspot guard is unchanged, uses real clicks plus `elementFromPoint`, and is green.

### Phase 2: Code Review — PASS
Issues: none blocking.

Fresh gates, run in WORKTREE_PATH, each one run alone:
- `npm run lint`: exit 1. All errors are in the gitignored `scripts/concertino/**/*.cjs` (CON-313); 0 are in any
  other file.
- `npx eslint --max-warnings=0` on the 7 changed source files: 0.
- Every other `.husky/pre-commit` step (34 of them, from check:repo-integrity to check:e2e-shard:selftest, with the
  lane TMPDIR): all exit 0.
- `npm test`: 134/134 root and 1332/1332 suites (13397 tests) frontend, exit 0. The cycle-1 `sessionResetGuard`
  collision does not recur when the suite runs alone.
- `npm --prefix frontend run build`: 0.

Skipped hooks (CON-185): the cycle-2 commits used `-n`, and the executor disclosed it with the CON-313 reason. My run
of every hook step above covers the content.

Pixel check against the new captures, using my own mutation files:

| Mutation | Result | Assertion |
| --- | --- | --- |
| main's pre-v3 rects | 12/12 fail | 4 |
| one rect deleted | 12/12 fail | 1 |
| one rect shrunk 40 | 12/12 fail | 4 |
| one rect shifted right 30 | 12/12 fail | 4 |
| one rect moved up 30 | 12/12 fail | 4 |
| one rect moved down 30 | 12/12 fail | 4 |
| one rect shifted left 30 | 1/12 fail | 4 |
| one rect shifted right 15 | 0/12 fail | — |
| one rect grown 40 | 0/12 fail | — |

The last three are the blind spots now recorded in design.md D5. Every mutation the spec delta names (delete, shift
30, shrink 40) fails. The executor did not re-run mutations; my run covers that.

Persisted outputs:
- /home/matt/Development/helio/.concertino/runs/HEL-1591/evidence/.concertino/scratch/HEL-1591/eval2/m-old.txt
- /home/matt/Development/helio/.concertino/runs/HEL-1591/evidence/.concertino/scratch/HEL-1591/eval2/m-delete.txt
- /home/matt/Development/helio/.concertino/runs/HEL-1591/evidence/.concertino/scratch/HEL-1591/eval2/m-shrink40.txt
- /home/matt/Development/helio/.concertino/runs/HEL-1591/evidence/.concertino/scratch/HEL-1591/eval2/m-right30.txt
- /home/matt/Development/helio/.concertino/runs/HEL-1591/evidence/.concertino/scratch/HEL-1591/eval2/m-left30.txt

Code review of the cycle-2 diff:
- `assertResting` and `storyBlockCount` are small and read real app selectors, and their errors name the case and
  theme.
- The `[type, title, shownTitle = title]` destructure keeps the fixture lookup separate from the shown title.
- Comments carry their reasons (CONTRIBUTING ticket-reference rule).
- No file is near the 400-line limit: `shell.mjs` is about 190 lines.

### Phase 3: UI Review — PASS
Issues: none.

- Servers ran on helio_hel1591, with DATABASE_URL exported in the same command as start-servers.sh. They were stopped
  with stop-servers.sh (`STOPPED ports=7023,9930`).
- `hel1562-landing-page`, `hel1591-landing-rects` and `hel1591-landing-hotspots`: 54/54 pass, 2 workers
  (/home/matt/Development/helio/.concertino/runs/HEL-1591/evidence/.concertino/scratch/HEL-1591/eval2/e2e-green.txt).
- The landing CSS and reel code are unchanged since cycle 1. The cycle-1 live checks still apply:
  - all four hotspots are hit-testable at 1440, 1100, 768 and 375;
  - real click and Tab+Enter work;
  - accessible names are present;
  - no horizontal scroll and no console errors.
  The new assets render in that unchanged frame.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- The pixel check's horizontal blind spots (left shift, shifts under 30 px, an over-large rect) are documented and
  guarded by the DOM measurement. A per-rectangle left/right content-edge check would close them if this check is
  ever relied on alone.
- og.jpg is a centre crop that cuts through the rail and the search chip. This is unchanged behaviour (D6) and is for
  the skeptic's visual judgment.
- Follow-up candidate, unchanged from cycle 1 (MINOR): `check:no-credential-leak:selftest` writes an unreadable file
  into `frontend/src/shared`, which breaks a jest run started at the same time.
