// HEL-2029 D6 -- the share viewer's parser for `dashboardBackground` on `GET /api/dashboards/:id/panels`. Strict about
// shape (it paints into CSS) and forgiving about absence: an older server, a missing field or anything that does not parse
// is the default background, never a failed page.

import {
  CANVAS_TEXTURES,
  GRADIENT_DIRECTIONS,
  type CanvasTexture,
  type DashboardBackground,
  type DashboardCanvas,
  type GradientDirection,
} from "../types/dashboard";
import { isImageFit, isUploadId } from "../../../theme/dashboardCanvasImage";

const HEX = /^#[0-9a-f]{6}$/i;

export const DEFAULT_DASHBOARD_BACKGROUND: DashboardBackground = {
  color: "transparent",
  gridColor: "transparent",
};

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

/** The canvas as the server serialises it, or `undefined` when it is absent or does not parse. */
export function parseDashboardCanvas(raw: unknown): DashboardCanvas | undefined {
  if (!isRecord(raw)) return undefined;
  if (raw.kind === "gradient") {
    const { stops, direction } = raw;
    if (
      Array.isArray(stops) &&
      stops.length >= 2 &&
      stops.length <= 3 &&
      stops.every((s) => typeof s === "string" && HEX.test(s)) &&
      GRADIENT_DIRECTIONS.includes(direction as GradientDirection)
    ) {
      return {
        kind: "gradient",
        stops: stops as string[],
        direction: direction as GradientDirection,
      };
    }
    return undefined;
  }
  if (raw.kind === "image") {
    // A second guard behind the resolver's: only a canonical UUID and a known fit survive parsing (HEL-2083 D4).
    return isUploadId(raw.uploadId) && isImageFit(raw.fit)
      ? { kind: "image", uploadId: raw.uploadId, fit: raw.fit }
      : undefined;
  }
  if (raw.kind === "texture" && CANVAS_TEXTURES.includes(raw.texture as CanvasTexture)) {
    return { kind: "texture", texture: raw.texture as CanvasTexture };
  }
  return undefined;
}

export function parseDashboardBackground(raw: unknown): DashboardBackground {
  if (!isRecord(raw)) return DEFAULT_DASHBOARD_BACKGROUND;
  const color = typeof raw.color === "string" && raw.color !== "" ? raw.color : "transparent";
  const gridColor =
    typeof raw.gridColor === "string" && raw.gridColor !== "" ? raw.gridColor : "transparent";
  const canvas = parseDashboardCanvas(raw.canvas);
  return canvas === undefined ? { color, gridColor } : { color, gridColor, canvas };
}
