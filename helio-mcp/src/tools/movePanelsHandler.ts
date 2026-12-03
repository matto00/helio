/**
 * `move_panels` (HEL-1768): patch semantics for dashboard layout, zod-free like `layoutHandlers.ts`.
 *
 * Reads the live layout, changes only the named fields of the named panels in the named
 * breakpoints, and writes with the read `layoutVersion` as the compare-and-set precondition, so a
 * write resolved against a stale read can never be stored. On a 409 (no `expectedLayoutVersion`)
 * it re-applies the SAME named changes to the conflict's current layout, at most `MAX_ATTEMPTS`
 * PATCHes in total, unless a panel it names changed concurrently (then it surfaces
 * `layout_conflict`: overwriting that panel would be silent loss).
 */

import type { HelioApi } from "../helioApi.js";
import { HelioLayoutConflictError } from "../httpClient.js";
import type { DashboardResponse } from "../types.js";
import {
  LAYOUT_BREAKPOINTS,
  type BreakpointLayouts,
  type LayoutBreakpoint,
  type LayoutItem,
} from "./layoutHandlers.js";

export const MAX_ATTEMPTS = 3;

export interface MoveItem {
  panelId: string;
  x?: number;
  y?: number;
  w?: number;
  h?: number;
}

export type MoveLayouts = Partial<Record<LayoutBreakpoint, MoveItem[]>>;

export interface MovePanelsConflict {
  error: "layout_conflict";
  reason: "named_panel_changed" | "attempts_exhausted" | "version_mismatch";
  message: string;
  changedPanelIds?: string[];
  attempts: number;
  currentLayoutVersion: number;
  dashboard: DashboardResponse;
  nextStep: string;
}

export type MovePanelsResult = { dashboard: DashboardResponse } | { conflict: MovePanelsConflict };

const FIELDS = ["x", "y", "w", "h"] as const;

const NEXT_STEP =
  "Re-plan against `dashboard.layout` and call `move_panels` again (`expectedLayoutVersion` is " +
  "optional; it re-reads the live layout and re-applies only your named changes).";

type LayoutSource = Pick<DashboardResponse, "layout" | "layoutVersion">;

function findItem(layout: LayoutSource["layout"], bp: LayoutBreakpoint, panelId: string) {
  return (layout[bp] ?? []).find((i) => i.panelId === panelId);
}

function sameGeometry(a: LayoutItem | undefined, b: LayoutItem | undefined): boolean {
  if (!a || !b) return a === b;
  return FIELDS.every((f) => a[f] === b[f]);
}

/** The whole named breakpoints with the named changes applied; throws (nothing sent) when a panel
 *  absent from a breakpoint is not given all four fields. */
function buildPatch(base: LayoutSource, named: MoveLayouts): BreakpointLayouts {
  const patch: BreakpointLayouts = {};
  for (const bp of LAYOUT_BREAKPOINTS) {
    const moves = named[bp];
    if (!moves) continue;
    const stored = [...((base.layout[bp] ?? []) as LayoutItem[])];
    for (const move of moves) {
      const at = stored.findIndex((i) => i.panelId === move.panelId);
      if (at < 0) {
        const missing = FIELDS.filter((f) => move[f] === undefined);
        if (missing.length > 0) {
          throw new Error(
            `Panel ${move.panelId} has no stored placement in ${bp}; give all of x, y, w, h ` +
              `(missing: ${missing.join(", ")}).`,
          );
        }
        stored.push(move as LayoutItem);
      } else {
        const next = { ...stored[at]! };
        for (const f of FIELDS) if (move[f] !== undefined) next[f] = move[f]!;
        stored[at] = next;
      }
    }
    patch[bp] = stored;
  }
  return patch;
}

/** Named panels whose stored item differs between two layouts, in any named breakpoint. */
function changedNamed(before: LayoutSource, after: LayoutSource, named: MoveLayouts): string[] {
  const changed = new Set<string>();
  for (const bp of LAYOUT_BREAKPOINTS) {
    for (const { panelId } of named[bp] ?? []) {
      if (
        !sameGeometry(findItem(before.layout, bp, panelId), findItem(after.layout, bp, panelId))
      ) {
        changed.add(panelId);
      }
    }
  }
  return [...changed];
}

function conflict(
  reason: MovePanelsConflict["reason"],
  message: string,
  attempts: number,
  dashboard: DashboardResponse,
  changedPanelIds?: string[],
): MovePanelsResult {
  return {
    conflict: {
      error: "layout_conflict",
      reason,
      message,
      ...(changedPanelIds ? { changedPanelIds } : {}),
      attempts,
      currentLayoutVersion: dashboard.layoutVersion,
      dashboard,
      nextStep: NEXT_STEP,
    },
  };
}

function normalize(input: {
  items?: MoveItem[];
  breakpoint?: LayoutBreakpoint;
  layouts?: MoveLayouts;
}): MoveLayouts {
  const { items, breakpoint, layouts } = input;
  if ((items === undefined) === (layouts === undefined)) {
    throw new Error("Pass exactly one of `items` (one breakpoint) or `layouts` (per-breakpoint).");
  }
  if (layouts !== undefined && breakpoint !== undefined) {
    throw new Error(
      "`breakpoint` applies to `items`; with `layouts`, name the breakpoints as keys.",
    );
  }
  const named: MoveLayouts = items !== undefined ? { [breakpoint ?? "lg"]: items } : layouts!;
  if (LAYOUT_BREAKPOINTS.every((bp) => !named[bp]?.length)) {
    throw new Error("Name at least one panel item in lg, md, sm or xs.");
  }
  for (const bp of LAYOUT_BREAKPOINTS) {
    const seen = new Set<string>();
    for (const move of named[bp] ?? []) {
      if (FIELDS.every((f) => move[f] === undefined)) {
        throw new Error(
          `Item for panel ${move.panelId} in ${bp} must change at least one of x, y, w, h.`,
        );
      }
      if (seen.has(move.panelId)) {
        throw new Error(`Panel ${move.panelId} is named more than once in ${bp}.`);
      }
      seen.add(move.panelId);
    }
  }
  return named;
}

/** After a successful write: every named item must be in the returned layout with the requested
 *  fields, else the backend dropped or altered it and success would be a lie. */
function verifyWritten(result: DashboardResponse, named: MoveLayouts): void {
  const bad: string[] = [];
  for (const bp of LAYOUT_BREAKPOINTS) {
    for (const move of named[bp] ?? []) {
      const got = findItem(result.layout, bp, move.panelId);
      if (!got || FIELDS.some((f) => move[f] !== undefined && got[f] !== move[f])) {
        bad.push(`${move.panelId} (${bp})`);
      }
    }
  }
  if (bad.length > 0) {
    throw new Error(
      `The write succeeded but the returned layout does not carry the requested placement for: ` +
        `${bad.join(", ")}. Re-read the dashboard with get_dashboard before assuming it applied.`,
    );
  }
}

export async function movePanelsHandler(
  api: HelioApi,
  input: {
    dashboardId: string;
    items?: MoveItem[];
    breakpoint?: LayoutBreakpoint;
    layouts?: MoveLayouts;
    expectedLayoutVersion?: number;
  },
): Promise<MovePanelsResult> {
  const { dashboardId, expectedLayoutVersion } = input;
  const named = normalize(input);

  const { panels, ...read } = await api.getDashboard(dashboardId);
  const live = new Set(panels.map((p) => p.id ?? p.snapshotId));
  for (const bp of LAYOUT_BREAKPOINTS) {
    for (const { panelId } of named[bp] ?? []) {
      // The backend silently DROPS items for panels not on the dashboard and answers 200, so an
      // unknown or deleted id must be refused here. Only the first read carries `panels`: a
      // retry's base is the 409 body's `dashboard`, which has none, so a retry relies on the
      // same-panel guard plus `verifyWritten`, which reports a named panel deleted meanwhile.
      if (!live.has(panelId)) {
        throw new Error(
          `Panel ${panelId} is not a live panel of dashboard ${dashboardId}; nothing was written.`,
        );
      }
    }
  }

  let base: DashboardResponse = read as DashboardResponse;
  if (expectedLayoutVersion !== undefined && base.layoutVersion !== expectedLayoutVersion) {
    return conflict(
      "version_mismatch",
      `The dashboard's layoutVersion is ${base.layoutVersion}, not the expected ${expectedLayoutVersion}; nothing was written.`,
      0,
      base,
    );
  }

  for (let attempts = 1; ; attempts++) {
    try {
      const result = await api.updateDashboardLayout(
        dashboardId,
        buildPatch(base, named),
        base.layoutVersion,
      );
      verifyWritten(result, named);
      return { dashboard: result };
    } catch (err) {
      if (!(err instanceof HelioLayoutConflictError) || expectedLayoutVersion !== undefined)
        throw err;
      const changed = changedNamed(base, err.current, named);
      if (changed.length > 0) {
        return conflict(
          "named_panel_changed",
          `Another writer changed panel(s) you named (${changed.join(", ")}); nothing was saved by this attempt.`,
          attempts,
          err.current,
          changed,
        );
      }
      if (attempts >= MAX_ATTEMPTS) {
        return conflict(
          "attempts_exhausted",
          `The layout kept changing (${attempts} attempts); nothing was saved.`,
          attempts,
          err.current,
        );
      }
      base = err.current;
    }
  }
}
