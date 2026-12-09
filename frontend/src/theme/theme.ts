export type Theme = "dark" | "light";

export const ThemeStorageKey = "helio-theme";
export const AccentStorageKey = "helio-accent";

// The out-of-the-box accent, before any user or server preference is known.
// Mirrors theme.css's per-theme `--app-accent` fallback exactly (dark:
// #f97316, light: #ea580c) — theme.css's light value alone doesn't clear
// WCAG AA as *text* color, but callers must stop painting text with the raw
// accent (F-050) rather than expect a single hex to work as both a solid
// accent and a body-text color in every theme.
export const DefaultAccentColorByTheme: Record<Theme, string> = {
  dark: "#f97316",
  light: "#ea580c",
};

export interface AccentPreset {
  label: string;
  hex: string;
}

export const ACCENT_PRESETS: AccentPreset[] = [
  { label: "Orange", hex: "#f97316" },
  { label: "Red", hex: "#ef4444" },
  { label: "Pink", hex: "#ec4899" },
  { label: "Purple", hex: "#a855f7" },
  { label: "Blue", hex: "#3b82f6" },
  { label: "Cyan", hex: "#06b6d4" },
  { label: "Green", hex: "#22c55e" },
  { label: "Yellow", hex: "#eab308" },
];

export interface DashboardAppearancePreset {
  label: string;
  background: string;
  gridBackground: string;
}

// Hand-tuned background + grid-background pairs. Values are raw picker hexes that
// feed into the 55 % / 62 % tint blend in `appearance.ts`, so the visible result
// stays close to the raw colors shown here in both themes. Dark presets read well
// on the dark app theme; the light presets below give the light theme options
// that don't wash out. Any preset works in either theme.
//
// Softened (saturation cut to about 55 % for the dark presets, 60 % for the light ones, hue and
// lightness kept) by migration V156, which rewrote dashboards that stored a pair of the old values.
// `dashboardAppearancePresets.migrationSync.test.ts` pins these to that migration's new values: a
// further change needs a new migration, since a dashboard stores the hexes, not a preset key.
export const DASHBOARD_APPEARANCE_PRESETS: DashboardAppearancePreset[] = [
  { label: "Twilight", background: "#20232f", gridBackground: "#263040" },
  { label: "Forest", background: "#121c16", gridBackground: "#18251e" },
  { label: "Plum", background: "#20182d", gridBackground: "#281f36" },
  { label: "Ember", background: "#22130d", gridBackground: "#291912" },
  { label: "Storm", background: "#181a20", gridBackground: "#1f222b" },
  { label: "Teal", background: "#0c191a", gridBackground: "#122426" },
  { label: "Rose", background: "#201317", gridBackground: "#291920" },
  { label: "Gold", background: "#18150a", gridBackground: "#221e10" },
  { label: "Paper", background: "#e7e2d8", gridBackground: "#f2eee5" },
  { label: "Mist", background: "#e3e7ec", gridBackground: "#f0f2f6" },
  { label: "Sage", background: "#e3e7e0", gridBackground: "#eef1ec" },
  { label: "Blush", background: "#ede5e7", gridBackground: "#f7eff1" },
];

export function isTheme(value: string | null): value is Theme {
  return value === "dark" || value === "light";
}

export function getInitialTheme(): Theme {
  if (typeof window === "undefined") {
    return "dark";
  }

  const storedTheme = window.localStorage.getItem(ThemeStorageKey);
  return isTheme(storedTheme) ? storedTheme : "dark";
}

export function getInitialAccentColor(theme: Theme): string {
  if (typeof window === "undefined") {
    return DefaultAccentColorByTheme[theme];
  }

  const stored = window.localStorage.getItem(AccentStorageKey);
  return stored !== null ? stored : DefaultAccentColorByTheme[theme];
}
