import { API_BASE_URL } from "../config/env";
import {
  CANVAS_IMAGE_FITS,
  type CanvasImageFit,
  type DashboardCanvas,
} from "../features/dashboards/types/dashboard";
import { parseHexColor, themeAppearancePalette, type RgbColor } from "./appearance";
import { adaptReadableTones, blendFloat } from "./panelReadableTones";
import type { DashboardCanvasPaint } from "./dashboardCanvas";
import type { Theme } from "./theme";

// HEL-2083 D4/D5 -- the image kind of the dashboard-canvas resolver, split out of `dashboardCanvas.ts` to keep that file
// small. It is the SINGLE enforcing point for what reaches CSS: the authenticated app passes the Redux appearance
// unparsed into `resolveDashboardCanvas`, so the UUID and fit guards live here, for both hosts.

const UPLOAD_ID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

type ImageCanvas = Extract<DashboardCanvas, { kind: "image" }>;

/** The canonical lowercase UUID the server stores; anything else is never put in CSS. */
export function isUploadId(value: unknown): value is string {
  return typeof value === "string" && UPLOAD_ID.test(value);
}

export function isImageFit(value: unknown): value is CanvasImageFit {
  return CANVAS_IMAGE_FITS.includes(value as CanvasImageFit);
}

/** The ONE builder of an upload's URL. In prod the SPA is on Firebase Hosting and the backend is a cross-site origin
 *  reached only through `API_BASE_URL`, so a root-relative URL would paint nothing there while dev (Vite proxy) works. */
export function uploadImageUrl(uploadId: string): string {
  return `${API_BASE_URL}/api/uploads/image/${uploadId}`;
}

function rgbOf(hex: string): RgbColor {
  return parseHexColor(hex) ?? { r: 0, g: 0, b: 0 };
}

/** The paint of an image canvas, or `null` when the canvas does not pass the guards (fail closed: no canvas).
 *
 *  Why two samples are enough. The scrim composites `scrimAlpha * app-bg + (1 - scrimAlpha) * pixel` per sRGB channel.
 *  Relative luminance is increasing in each channel, so the composite's luminance over ANY image pixel lies between the
 *  composite over #000000 and over #ffffff. The contrast of a fixed text colour against a backdrop is monotonic in the
 *  backdrop's luminance on each side of the text's own luminance, so its minimum over all pixels is at one of those two
 *  samples, PROVIDED no text luminance sits strictly between the two samples while failing; both samples passing 4.5:1 and
 *  the samples' luminance span ratio being below 20.25 rules that out. `dashboardCanvasImage.test.ts` checks the bound
 *  numerically on a sweep of grey and saturated pixels. */
export function resolveImagePaint(
  theme: Theme,
  canvas: ImageCanvas,
  scrimAlpha: number,
): DashboardCanvasPaint | null {
  if (!isUploadId(canvas.uploadId) || !isImageFit(canvas.fit)) return null;
  const palette = themeAppearancePalette[theme];
  const appBase = rgbOf(palette.appBackground);
  const samples = [
    blendFloat({ r: 0, g: 0, b: 0 }, appBase, scrimAlpha),
    blendFloat({ r: 255, g: 255, b: 255 }, appBase, scrimAlpha),
  ];
  const adapted = adaptReadableTones(theme, samples, rgbOf(palette.defaultText));
  return {
    kind: "image",
    scrim: true,
    adaptive: true,
    image: `url("${uploadImageUrl(canvas.uploadId)}")`,
    imageFit: canvas.fit,
    // The image's own mean is unknown to CSS, so pinned cells and the sticky header use the opaque theme background.
    pinnedFill: "var(--app-bg)",
    samples,
    adapted: {
      textMuted: adapted.muted,
      success: adapted.tones.success,
      warning: adapted.tones.warning,
      error: adapted.tones.error,
      secondaryMix: adapted.secondaryMix,
    },
  };
}
