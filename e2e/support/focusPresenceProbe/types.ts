// HEL-520 — shared measurement core for the AC2 focus-presence guard
// (focus-presence-guard.spec.ts) and its regression harness
// (hel520-focus-presence-guard.regression.spec.ts), on the
// touchTargetProbe.ts/HEL-813 pattern: one module both specs import, so
// "the same measurement logic goes red on the known-bad shape" is
// guaranteed by import, not just asserted in prose (design.md D6).
// HEL-520 CR1 (evaluation-1.md) — the enforced floor is 3.0, WCAG 2.1 SC
// 1.4.11's non-text-contrast requirement, NOT `stateContrast.mjs`'s
// `CONTRAST_THRESHOLD` (1.1). That constant's own header comment
// disclaims exactly this use: "NOT a WCAG text-legibility threshold... no
// adjacent-surface pair in this theme, good or bad, comes close to WCAG's
// 3:1/4.5:1" — it was derived for HEL-866's hover-SURFACE question, a
// "measurably different" bar, not a focus indicator's legibility bar.
// design.md D1c, tasks.md 2.1, and the accessible-focus-indicator spec
// delta all say "the 3:1 non-text floor" — this constant makes the code
// match every artifact that describes it (branch (a) of CR1, per the
// orchestrator's explicit steer).
export const FOCUS_NONTEXT_CONTRAST_THRESHOLD = 3.0;

export interface RawIndicator {
  outlineColor: string;
  outlineStyle: string;
  outlineWidth: number;
  outlineOffset: number;
  boxShadow: string;
  borderColor: string;
  backgroundColor: string;
}

export interface ElementRect {
  left: number;
  top: number;
  right: number;
  bottom: number;
}

export interface IndicatorSnapshot {
  rect: ElementRect;
  raw: RawIndicator;
}

export type EvaluableHandle = {
  evaluate: <R>(fn: (el: Element, arg?: unknown) => R, arg?: unknown) => Promise<R>;
};
