// HEL-2033 (design.md D3/D5): the external store behind the pipeline pane handles. It owns the stored sizes, the applied
// (clamped) sizes and the ranges, and paints them as CSS custom properties on the `.spine-body` element imperatively, so
// the layout, the steps list, the editor and the preview never re-render for a size change: only the handles subscribe.

import { clampSize } from "../../../../shared/ui/paneSeparatorMath";
import {
  PREVIEW_MIN,
  UNMEASURED_RANGES,
  centreColumnMin,
  disclosureOutputRange,
  editorRange,
  outputRange,
  spineRange,
  type PaneId,
  type PaneRange,
} from "./paneSizeRanges";
import { readPaneSizes, writePaneSizes, type PaneSizes } from "./paneSizesStore";

export type LiveLayout = "column" | "disclosure";

export interface PaneSnapshot extends PaneRange {
  /** The pane's applied size in px (the stored size clamped into the range, else the measured default). */
  applied: number;
}

const FIELD: Record<PaneId, keyof PaneSizes> = {
  spine: "spineWidth",
  output: "outputWidth",
  disclosureOutput: "disclosureOutputHeight",
  editor: "editorHeight",
};

const PROPERTY: Record<PaneId, string> = {
  spine: "--pipeline-spine-size",
  output: "--pipeline-live-output-size",
  disclosureOutput: "--pipeline-disclosure-output-size",
  editor: "--pipeline-editor-size",
};

const SELECTOR = {
  spine: ".spine-body__spine",
  output: ".spine-body__live-output",
  disclosureOutput: ".spine-body__live-output-scroll",
  editor: ".spine-body__editor",
} as const;

const IDS: readonly PaneId[] = ["spine", "output", "disclosureOutput", "editor"];

const initial = (id: PaneId): PaneSnapshot => ({ applied: 0, ...UNMEASURED_RANGES[id] });

export class PaneSizeStore {
  private body: HTMLElement | null = null;
  private stored: PaneSizes = {};
  private userId: string | null = null;
  private layout: LiveLayout = "column";
  private previewing: PaneId | null = null;
  private observer: ResizeObserver | null = null;
  private observed = new WeakSet<Element>();
  private listeners = new Set<() => void>();
  private snapshots: Record<PaneId, PaneSnapshot> = {
    spine: initial("spine"),
    output: initial("output"),
    disclosureOutput: initial("disclosureOutput"),
    editor: initial("editor"),
  };

  subscribe = (listener: () => void): (() => void) => {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  };

  snapshot(id: PaneId): PaneSnapshot {
    return this.snapshots[id];
  }

  attach(body: HTMLElement, userId: string | null, layout: LiveLayout): () => void {
    this.body = body;
    this.userId = userId;
    this.layout = layout;
    this.stored = readPaneSizes(userId);
    if (typeof ResizeObserver !== "undefined") {
      this.observer = new ResizeObserver(() => this.refresh());
    }
    this.refresh();
    return () => {
      this.observer?.disconnect();
      this.observer = null;
      this.observed = new WeakSet();
      this.body = null;
    };
  }

  setLayout(layout: LiveLayout): void {
    if (layout === this.layout) return;
    this.layout = layout;
    this.refresh();
  }

  /** Re-derives every applied size and range from the live page size and repaints; notifies only on a change. */
  refresh(): void {
    const body = this.body;
    if (body === null || this.previewing !== null) return;
    const before = IDS.map((id) => this.snapshots[id]);
    const rect = body.getBoundingClientRect();
    const measured = rect.width > 0;
    const column = this.layout === "column";
    if (!measured) {
      for (const id of IDS) this.settle(id, UNMEASURED_RANGES[id]);
    } else {
      if (column) this.settle("output", outputRange(rect.width, this.measure("spine")));
      const spine = this.settle(
        "spine",
        spineRange(rect.width, column ? this.snapshots.output.applied : 0),
      );
      if (column) this.settle("output", outputRange(rect.width, spine));
      else this.settle("output", UNMEASURED_RANGES.output);
      this.settle("disclosureOutput", disclosureOutputRange(rect.height, this.centreMinNow()));
      this.settle("editor", this.editorRangeNow());
    }
    this.observeElements(body);
    if (IDS.some((id, index) => this.snapshots[id] !== before[index])) {
      this.listeners.forEach((listener) => listener());
    }
  }

  /** The pane's current rendered size, read when a drag or a key press starts. */
  startValue(id: PaneId): number {
    return this.measure(id);
  }

  /** A drag frame: paints only; no store state changes and nothing re-renders. */
  preview(id: PaneId, px: number): void {
    this.previewing = id;
    this.body?.style.setProperty(PROPERTY[id], `${px}px`);
  }

  /** The handle that was previewing went away (layout flip, step deselected, section closed) before its drag ended:
   *  repaint from the stored sizes and let the window-resize clamp run again. */
  release(id: PaneId): void {
    if (this.previewing !== id) return;
    this.previewing = null;
    this.refresh();
  }

  commit(id: PaneId, px: number): void {
    this.previewing = null;
    const { min, max } = this.snapshots[id];
    // Stored sizes are always inside the range (what `settle` applies): the handle never hands over a size outside it.
    this.stored = { ...this.rebased(id), [FIELD[id]]: clampSize(px, min, max) };
    writePaneSizes(this.userId, this.stored);
    this.refresh();
  }

  /** The stored sizes with every OTHER pane's stored size re-based to what it is applied at now (design.md D3): a window
   *  shrink keeps the stored size so a wider window restores it, but the first user resize afterwards must not spend a
   *  neighbour's stale stored size (it would lock the pane being dragged and let the neighbour grow into freed room). */
  private rebased(except: PaneId): PaneSizes {
    const next = { ...this.stored };
    for (const id of IDS) {
      const stored = next[FIELD[id]];
      if (id === except || stored === undefined) continue;
      if (id === "output" && this.layout !== "column") continue;
      if (id === "disclosureOutput" && this.layout === "column") continue;
      const applied = this.snapshots[id].applied;
      if (applied > 0 && Math.abs(applied - stored) > 0.5) next[FIELD[id]] = applied;
    }
    return next;
  }

  /** A cancelled drag: repaint from the stored sizes. */
  cancel(): void {
    this.previewing = null;
    this.refresh();
  }

  reset(id: PaneId): void {
    this.previewing = null;
    const next = this.rebased(id);
    delete next[FIELD[id]];
    this.stored = next;
    writePaneSizes(this.userId, next);
    this.refresh();
  }

  private settle(id: PaneId, range: PaneRange): number {
    const stored = this.stored[FIELD[id]];
    let applied: number;
    if (stored !== undefined) {
      applied = clampSize(stored, range.min, range.max);
      this.body?.style.setProperty(PROPERTY[id], `${applied}px`);
    } else {
      this.body?.style.removeProperty(PROPERTY[id]);
      // An unsized pane is applied at its PAINTED size, which can sit outside the range (the narrow-desktop editor floor
      // of 290px, HEL-1685/HEL-1704, or an Output default wider than a shrunk window leaves room for). Neighbour range
      // math must see what is on screen; the handle widens its own maximum to cover it (SpinePaneHandle).
      applied = this.measure(id);
    }
    const current = this.snapshots[id];
    if (
      Math.abs(current.applied - applied) > 0.01 ||
      current.min !== range.min ||
      current.max !== range.max
    ) {
      this.snapshots[id] = { applied, ...range };
    }
    return applied;
  }

  private measure(id: PaneId): number {
    if (id === "output" && this.layout !== "column") return 0;
    const el = this.body?.querySelector(SELECTOR[id]);
    if (el == null) return 0;
    const rect = el.getBoundingClientRect();
    return id === "spine" || id === "output" ? rect.width : rect.height;
  }

  /** The centre column's padding and the gap between its editor and preview, read from the live styles. */
  private centreMetrics(): { main: HTMLElement | null; gap: number; paddingY: number } {
    const main = this.body?.querySelector<HTMLElement>(".spine-body__main") ?? null;
    if (main === null) return { main, gap: 0, paddingY: 0 };
    const style = getComputedStyle(main);
    return {
      main,
      gap: parseFloat(style.rowGap || "0") || 0,
      paddingY:
        (parseFloat(style.paddingTop || "0") || 0) + (parseFloat(style.paddingBottom || "0") || 0),
    };
  }

  private centreMinNow(): number {
    const { gap, paddingY } = this.centreMetrics();
    return centreColumnMin(gap, paddingY);
  }

  private editorRangeNow(): PaneRange {
    const { main, gap, paddingY } = this.centreMetrics();
    if (main === null || main.querySelector(SELECTOR.editor) === null)
      return UNMEASURED_RANGES.editor;
    return editorRange(main.getBoundingClientRect().height - paddingY, PREVIEW_MIN, gap);
  }

  private observeElements(body: HTMLElement): void {
    const observer = this.observer;
    if (observer === null) return;
    const targets = [
      body,
      body.querySelector(".spine-body__main"),
      body.querySelector(SELECTOR.editor),
    ];
    targets.push(body.querySelector(SELECTOR.disclosureOutput));
    for (const el of targets) {
      if (el !== null && !this.observed.has(el)) {
        this.observed.add(el);
        observer.observe(el);
      }
    }
  }
}
