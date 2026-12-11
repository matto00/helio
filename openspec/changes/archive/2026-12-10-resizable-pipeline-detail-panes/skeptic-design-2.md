## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD fdca1a0760b196cebe39675f5ba0dfd663c4725a. The change dir is untracked, so I read the artifacts from the worktree.

### What I verified (with evidence)

- **Spawn-cwd guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/resizable-pipeline-detail-panes/HEL-2033`.
- **Artifacts read in full:** ticket.md, proposal.md, design.md, tasks.md and specs/pipeline-detail-resizable-panes/spec.md. I read the round-1 report only to check each of its change requests against the current text.
- **Round-1 CR1 (the existing `--pipeline-live-output-width`) is resolved.**
  - The live CSS matches design.md's Context section: `PipelineSpineLayout.css:11` sets it to `0px`, `:83` overrides it to a clamp in the column rule, and `:35` and `:87` read it as the third track.
  - D2 now adds a separate `--pipeline-live-output-size` that only the column rule reads, so the disclosure layout cannot get a third track.
  - An e2e assertion covers that case: spec "A stored Output width does not leak", and task 1.2.
  - I grepped `frontend/src` for the four new property names and `--pipeline-spine-track`. None is used today, as the design claims.
- **Round-1 CR2 (handle placement and state ownership) is resolved.** D5 gives each handle's parent and positioning:
  - The steps and column-Output handles are absolute children of `.spine-body`, so neither sits inside a scroller.
  - The editor/preview handle is a zero-height flex item. Its negative `margin-block` keeps the net gap at `--space-3`. I checked the arithmetic: two flex gaps minus `--space-3` leaves exactly `--space-3`.
  - The disclosure handle sits outside the new inner scroll wrapper.
  - Ownership is concrete: an external store with no React state in the layout, and `useSyncExternalStore` per handle.
  - The red-first render-count test has a mutation, so the "commit re-renders only the handles" claim is testable.
  - The `cqi` handling is correct. `.spine-body` has no `container-type`, so `cqi` resolves against `.pipeline-detail-page--spine` for both the tracks and the handles.
- **Round-1 CR3 (chart height) is resolved.**
  - D6 and the spec choose aspect-driven height: 3:2, between 220px and 480px, for the column layout's chart card only.
  - Non-chart cards keep 220px.
  - The e2e asserts canvas width and height mid-drag.
  - The live code matches: `live-output__card { height: 220px }` is in LiveOutputColumn.css, the card is rendered in `LiveOutputBody.tsx:93`, and `kind === "chart"` is in `LiveOutputRender.tsx:95`.
- **Round-1 CR4 (vertical pane semantics) is resolved.** D10 states:
  - A stored value is a fixed height (editor `flex: 0 0`, disclosure scroller `height`).
  - A resize starts from the measured height.
  - A press and release with no movement commits nothing.
  - The stored height applies to every step.
  - A double-click returns the pane to content sizing.
  - Each point has an e2e acceptance signal in the spec and in task 1.2.
- **Round-1 non-blocking notes are addressed.**
  - The Standing Constraints section is filled in.
  - D6 names `ChartPanel` and `autoResize` and warns about the lazy canvas.
  - D7 lists `#app-main-content` (`App.tsx:186`) and `.app-body` (`App.tsx:183`) and enumerates the remaining scrollers at runtime.
  - The D3 applied-versus-stored split has an e2e for both halves.
- **AC trace:**
  - AC1 (handles, keyboard, label): spec Req 1–2, D1, D8.
  - AC2 (outer scrollHeight equals clientHeight): spec Req 5, D7, tasks 1.2, 1.4 and 2.5.
  - AC3 (min/max and window clamp): spec Req 3, D2–D3.
  - AC4 (chart larger, live): spec Req 6, D6.
  - AC5 (phone): spec Req 8, D8.
  - Ticket bullet on persistence and reset: spec Req 4 and Req 2, D4.
  - No AC is uncovered and nothing is out of scope. No API or schema delta is needed, because the change is frontend only.
- **Supporting facts checked:**
  - `state.auth.currentUser` exists (`authSlice.ts:29`).
  - `useSyncExternalStore` is already used in-tree (`useIsPhoneShell.ts`).
  - `PipelineSpineLayout.tsx` is 374 lines.
  - The existing tests that touch the restructured classes are `hel1704`, `hel1685`, `hel1632` and `PipelineDetailPage.spine.test.tsx:188`. The Risks section requires them to stay green.

### Verdict: CONFIRM

The four round-1 defects are fixed in the artifacts, and the design now matches the live code. The issues left are wording and calibration items that a competent implementer can handle. None blocks execution.

### Non-blocking notes

1. **The tasks name a different hook file than the design.** Task 2.3 says `usePaneSizes.ts`, but D5 and D9 say `spine/usePaneSizeController.ts`. Task 2.3 also leaves out `spine/SpinePaneHandle.tsx`. Follow the design (D5/D9) and use its file names.
2. **The disclosure handle's parent is worded ambiguously.** "The handle is the wrapper's first child" could be read as the new scroll wrapper. The intent is clear from "Placement (none inside a scroller)" and from making the outer element a flex column: the handle is the first child of the OUTER `.spine-body__live-output`, above `.spine-body__live-output-scroll`. Build it that way; a handle inside the scroller would scroll out of view.
3. **D6's figure for the default chart height is off.** At 1280x800 with the 248px context list open, the body is about 976px wide (1280 − 56 rail − 248 list). That puts the column layout's Output at its 340px floor, so the card is about 307px wide. A 3:2 card would be 205px tall, which the 220px floor overrides. The design's "~348px inner width gives ~232px" is wrong, but the conclusion (no visible change at default) still holds.
4. **The Output has little room to grow at the reference viewport.** Under the same geometry, the Output's maximum is `min(720, 976 − ~273 spine − 320)`, about 383px. So the Output can grow only about 43px unless the steps list is narrowed first. The chart then gets taller only from about 330px of card width, so the "drag 120px, larger height" e2e passes by roughly 13px.
   - Record the measured headroom at 1280x800, with the context list both open and collapsed, in tasks.md.
   - Pick an e2e geometry with a clear margin.
   - If the headroom looks useless in the running app, reconsider the 320px centre minimum, with the measured reason recorded as D2 allows. The owner's stated intent is "so a chart can be made larger".
5. **The idle hairline differs from the in-tree splitter.** D1 draws an idle 1px `--app-border-subtle` hairline. `ContextListSeparator` is transparent when idle and shows `--app-border-strong` only on hover or drag (`ContextList.css:80-99`).
   - On the two vertical handles, an idle hairline doubles the column borders that already exist (`border-right` on the spine, `border-left` on the Output).
   - On the editor/preview handle, it adds a line that is not there today.
   - Match the existing splitter (transparent when idle), or justify the difference in DESIGN.md. D5's "identical spacing" screenshot pair should be read as identical in appearance too.
6. **The z-index has no scale token.** D5 says "z-index from the existing scale", but the scale only has `--z-popover-scrim`, `--z-popover` and `--z-toast` (`theme.root.css:115-117`). Using any of them for a handle would be wrong. The in-tree precedent is a local `z-index: 1` (`ContextList.css:77`).
7. **The steps-list handle overlaps the steps scrollbar.** Its 8px hit area, centred on the boundary, covers about 4px of `.spine-body__spine`'s scrollbar on systems with classic scrollbars. Confirm in the running app that the scrollbar can still be dragged.
8. **"A chart kind" is a single kind.** In `LiveOutputRender.tsx`, the only chart kind is `"chart"`. The `--chart` modifier should key on the same condition the renderer uses: `kind === "chart"` with a valid chart config. That avoids giving the aspect sizing to the fallback state for an invalid chart.
