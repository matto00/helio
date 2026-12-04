export interface RgbColor {
  r: number;
  g: number;
  b: number;
}

export const readableLightText = "#fdfcfa";
export const readableDarkText = "#181511";

export function parseHexColor(value: string): RgbColor | null {
  const match = /^#([0-9a-f]{6})$/i.exec(value);
  if (match === null) {
    return null;
  }

  const [, hex] = match;

  return {
    r: Number.parseInt(hex.slice(0, 2), 16),
    g: Number.parseInt(hex.slice(2, 4), 16),
    b: Number.parseInt(hex.slice(4, 6), 16),
  };
}

export function blendColors(base: RgbColor, tint: RgbColor, tintStrength: number): RgbColor {
  const strength = Math.max(0, Math.min(1, tintStrength));
  const baseStrength = 1 - strength;

  return {
    r: Math.round(base.r * baseStrength + tint.r * strength),
    g: Math.round(base.g * baseStrength + tint.g * strength),
    b: Math.round(base.b * baseStrength + tint.b * strength),
  };
}

export function toRgbString(color: RgbColor, alpha = 1): string {
  return `rgba(${color.r}, ${color.g}, ${color.b}, ${alpha})`;
}

export function toHexColor(color: RgbColor): string {
  const channel = (value: number) => value.toString(16).padStart(2, "0");
  return `#${channel(color.r)}${channel(color.g)}${channel(color.b)}`;
}

function getRelativeLuminance(color: RgbColor): number {
  const channels = [color.r, color.g, color.b].map((channel) => {
    const normalized = channel / 255;
    return normalized <= 0.03928 ? normalized / 12.92 : ((normalized + 0.055) / 1.055) ** 2.4;
  });

  return 0.2126 * channels[0] + 0.7152 * channels[1] + 0.0722 * channels[2];
}

export function getContrastRatio(first: RgbColor, second: RgbColor): number {
  const lighter = Math.max(getRelativeLuminance(first), getRelativeLuminance(second));
  const darker = Math.min(getRelativeLuminance(first), getRelativeLuminance(second));
  return (lighter + 0.05) / (darker + 0.05);
}
