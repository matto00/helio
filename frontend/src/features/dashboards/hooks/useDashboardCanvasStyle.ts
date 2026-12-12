import { useMemo, type CSSProperties } from "react";

import { resolveDashboardCanvas } from "../../../theme/dashboardCanvas";
import type { Theme } from "../../../theme/theme";
import type { DashboardAppearance, DashboardBackground } from "../types/dashboard";

// HEL-2029 D3 -- the one place a dashboard appearance becomes inline custom properties and data attributes. Consumed by
// exactly three hosts: `App.tsx` (the shell), `PanelList.tsx` (the grid colour) and `PublicDashboardViewerPage.tsx` (the
// share view). Every rule that reads them lives in `app/App.dashboardCanvas.css`.

export interface DashboardCanvasHostProps {
  "data-dashboard-canvas"?: "color" | "gradient" | "texture" | "image";
  "data-dashboard-texture"?: "grain" | "paper";
  "data-dashboard-scrim"?: "";
  "data-dashboard-adapted"?: "";
}

export interface DashboardCanvasStyle {
  /** Custom properties for the host element (`.app-shell`, `.public-dashboard-canvas`). */
  style: CSSProperties;
  /** `--dashboard-grid-background-override` for the grid element (`.panel-list`, the share grid); empty with a canvas. */
  gridStyle: CSSProperties;
  /** Data attributes for the host element. */
  attributes: DashboardCanvasHostProps;
  /** A stable key of the adapted text colours, for a consumer that reads computed styles (the chart option). */
  adaptedKey: string;
}

const EMPTY: DashboardCanvasStyle = { style: {}, gridStyle: {}, attributes: {}, adaptedKey: "" };

/** The share view's background is an appearance with the colours renamed. */
export function backgroundToAppearance(background: DashboardBackground): DashboardAppearance {
  return {
    background: background.color,
    gridBackground: background.gridColor,
    ...(background.canvas === undefined ? {} : { canvas: background.canvas }),
  };
}

export function useDashboardCanvasStyle(
  theme: Theme,
  appearance: DashboardAppearance | undefined,
): DashboardCanvasStyle {
  return useMemo(() => {
    if (appearance === undefined) return EMPTY;
    const paint = resolveDashboardCanvas(theme, appearance);
    const style: Record<string, string> = {};
    const attributes: DashboardCanvasHostProps = {};
    if (paint.kind !== "default") attributes["data-dashboard-canvas"] = paint.kind;
    if (paint.scrim) attributes["data-dashboard-scrim"] = "";
    if (paint.backgroundOverride !== undefined) {
      style["--dashboard-background-override"] = paint.backgroundOverride;
    }
    if (paint.image !== undefined) style["--dashboard-canvas-image"] = paint.image;
    if (paint.imageFit !== undefined) style["--dashboard-canvas-size"] = paint.imageFit;
    if (paint.pinnedFill !== undefined) style["--dashboard-pinned-fill"] = paint.pinnedFill;
    if (paint.texture !== undefined) attributes["data-dashboard-texture"] = paint.texture;
    if (paint.backdrop !== undefined) style["--dashboard-panel-backdrop"] = paint.backdrop;
    let adaptedKey = "";
    if (paint.adaptive) {
      attributes["data-dashboard-adapted"] = "";
      const { adapted } = paint;
      style["--dashboard-text-muted"] = adapted.textMuted;
      style["--dashboard-tone-success"] = adapted.success;
      style["--dashboard-tone-warning"] = adapted.warning;
      style["--dashboard-tone-error"] = adapted.error;
      style["--dashboard-secondary-text-mix"] = `${adapted.secondaryMix}%`;
      adaptedKey = [
        adapted.textMuted,
        adapted.success,
        adapted.warning,
        adapted.error,
        adapted.secondaryMix,
      ].join("|");
    }
    const gridStyle: Record<string, string> =
      paint.gridOverride === undefined
        ? {}
        : { "--dashboard-grid-background-override": paint.gridOverride };
    return {
      style: style as CSSProperties,
      gridStyle: gridStyle as CSSProperties,
      attributes,
      adaptedKey,
    };
  }, [theme, appearance]);
}
