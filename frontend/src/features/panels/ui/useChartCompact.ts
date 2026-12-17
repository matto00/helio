import { useCallback, useEffect, useState, useSyncExternalStore, type RefObject } from "react";

// HEL-UI-SWEEP (F-094/F-026/F-028) — chart-internal density should react to
// the chart's own measured size, not only the mobile-stack-only `compact`
// boolean (`MobilePanelStack.tsx` forwards `compact` unconditionally to
// every chart it renders, regardless of the panel's actual height). ECharts'
// canvas-rendered legend/axis chrome can't be reached by a CSS container
// query — it isn't DOM — so this is the JS-side equivalent, measured on the
// chart's own wrapper (not `.panel-card` itself) so a short *chart* inside a
// taller card (e.g. one with a footnote annotation) still triggers it.

/** Generic small-chart tier (axis-label font shrink + a `grid` sized for the
 *  shrunk labels, F-028): mirrors `panel-card`'s own compact container-query
 *  threshold (`PanelContent.css`, `@container panel-card (max-height:
 *  179px)`) so chart-internal density degrades at the same size the rest of
 *  the card's own chrome does. Applies to every chart type. */
export const CHART_COMPACT_HEIGHT_PX = 179;

/** Pie-only legend-hide tier (F-026): a pie's own outer data-labels extend
 *  well outside its donut radius, so a top/bottom legend collides with them
 *  at a *taller* canvas height than the generic axis-label squeeze does.
 *  Live-repro'd on two default-sized (`h: 4`) chart panels — "Skeptic Pie
 *  Agg Test" (canvas ~227px) and "Mobile Title Test" (canvas ~198px), HEL-248
 *  Chart Config Eval — both garbled the legend into the outer labels. Set
 *  comfortably above both so the default panel size clears it; a
 *  one-row-taller pie panel (`h: 5`+, ~290px+ canvas) keeps its legend. */
export const PIE_LEGEND_HIDE_HEIGHT_PX = 250;

/** HEL-1566 -- bar category labels are fitted to the canvas width, which is only needed to this step: rounding DOWN
 *  (the fit is then never wider than the canvas) means dragging a panel edge rebuilds the option once per step, not
 *  once per frame. */
export const CHART_WIDTH_STEP_PX = 32;

export function stepChartWidth(width: number): number {
  return Number.isFinite(width) && width > 0
    ? Math.floor(width / CHART_WIDTH_STEP_PX) * CHART_WIDTH_STEP_PX
    : 0;
}

/** The part of an ECharts instance `resyncChartSize` uses. */
export interface SizedChart {
  getDom?: () => HTMLElement;
  isDisposed?: () => boolean;
  getWidth: () => number;
  getHeight: () => number;
  resize: (opts: { width: "auto"; height: "auto" }) => void;
}

/** Resizes the chart when its container no longer matches it. echarts-for-react's own resize watcher is started late
 *  (after the chart's temporary instance is disposed) and drops its first notification, so a panel that is resized
 *  while a chart is being created can keep its first canvas size. `ChartPanel` calls this when the chart reports
 *  ready (a resize of any size before that) and whenever the measured width step of a bar chart changes (one after). */
export function resyncChartSize(chart: SizedChart): void {
  const dom = chart.getDom?.();
  if (chart.isDisposed?.()) return;
  if (dom && (dom.clientWidth !== chart.getWidth() || dom.clientHeight !== chart.getHeight())) {
    chart.resize({ width: "auto", height: "auto" });
  }
}

/** The observed element's width rounded down to `CHART_WIDTH_STEP_PX`, or `0` while unmeasured (jsdom) or when
 *  `enabled` is false (every chart type but a bar: they never rebuild for a width change). An external store: the first
 *  render reads 0 (the ref is not attached yet) and React re-reads the snapshot in a passive effect after mounting.
 *  That re-read is too late for the chart itself: a chart already mounted would draw the changed option on
 *  echarts-for-react's temporary instance and play its entrance twice. `ChartPanel` therefore mounts a bar chart one
 *  commit later, once the wrapper is attached, so its first option already carries this width. A resize inside one
 *  step is an equal snapshot, so it does not re-render. */
export function useMeasuredChartWidthStep(
  ref: RefObject<HTMLElement | null>,
  enabled: boolean,
): number {
  const subscribe = useCallback(
    (onChange: () => void) => {
      const node = ref.current;
      if (!enabled || !node || typeof ResizeObserver === "undefined") return () => {};
      const observer = new ResizeObserver(onChange);
      observer.observe(node);
      return () => observer.disconnect();
    },
    [ref, enabled],
  );
  const getSnapshot = useCallback(() => {
    const node = ref.current;
    return enabled && node ? stepChartWidth(node.clientWidth) : 0;
  }, [ref, enabled]);
  return useSyncExternalStore(subscribe, getSnapshot, () => 0);
}

/** The observed element's content-box height in px, or `0` before the first
 *  measurement / in environments without `ResizeObserver` — jsdom/Jest
 *  included, matching the desktop-representative fallback other panel-grid
 *  tests rely on (callers should treat `0` as "unmeasured", not "zero
 *  height"). */
export function useMeasuredChartHeight(ref: RefObject<HTMLElement | null>): number {
  const [height, setHeight] = useState(0);

  useEffect(() => {
    const node = ref.current;
    if (!node || typeof ResizeObserver === "undefined") return;
    const observer = new ResizeObserver((entries) => {
      setHeight(entries[0]?.contentRect.height ?? 0);
    });
    observer.observe(node);
    return () => observer.disconnect();
  }, [ref]);

  return height;
}
