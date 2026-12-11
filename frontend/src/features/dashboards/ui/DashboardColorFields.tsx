import {
  dashboardAppearanceEditorFallback,
  dashboardGridAppearanceEditorFallback,
  defaultDashboardAppearance,
  getColorInputValue,
  resolveDashboardBackground,
  resolveDashboardGridBackground,
} from "../../../theme/appearance";
import { DASHBOARD_APPEARANCE_PRESETS, type DashboardAppearancePreset } from "../../../theme/theme";
import { useTheme } from "../../../theme/ThemeProvider";

// The flat-colour controls of the dashboard appearance editor: the 12 presets (plus Default) and the two colour inputs.

// F-098 — a synthetic "preset" that clears both fields back to the actual
// default a brand-new dashboard starts in ("transparent"), so there's a
// supported path back to no override. Deliberately local rather than added
// to `DASHBOARD_APPEARANCE_PRESETS` (theme.ts) — it isn't a color choice
// like the other 12, and this way it always renders first regardless of
// that list's own ordering.
const DEFAULT_APPEARANCE_PRESET: DashboardAppearancePreset = {
  label: "Default",
  background: defaultDashboardAppearance.background,
  gridBackground: defaultDashboardAppearance.gridBackground,
};

// Default first, then the 12 color presets (F-098).
const PRESETS_WITH_DEFAULT = [DEFAULT_APPEARANCE_PRESET, ...DASHBOARD_APPEARANCE_PRESETS];

export function DashboardColorFields({
  background,
  gridBackground,
  onBackgroundChange,
  onGridBackgroundChange,
}: {
  background: string;
  gridBackground: string;
  onBackgroundChange: (value: string) => void;
  onGridBackgroundChange: (value: string) => void;
}) {
  const { theme } = useTheme();
  const selectedPresetLabel =
    PRESETS_WITH_DEFAULT.find(
      (p) => p.background === background && p.gridBackground === gridBackground,
    )?.label ?? null;

  return (
    <>
      <div
        className="dashboard-appearance-editor__presets"
        role="group"
        aria-label="Dashboard appearance presets"
      >
        {PRESETS_WITH_DEFAULT.map((preset) => {
          const isSelected = selectedPresetLabel === preset.label;
          const isDefault = preset === DEFAULT_APPEARANCE_PRESET;
          // F-200: resolve each preset through the theme (the same functions the header
          // preview swatches already use above) before painting the button swatch, so it
          // agrees with the header preview and with what the dashboard actually renders
          // after applying the preset, instead of showing the raw picker hex.
          const resolvedPresetBg =
            resolveDashboardBackground(theme, {
              background: preset.background,
              gridBackground: preset.gridBackground,
            }) ?? preset.background;
          const resolvedPresetGridBg =
            resolveDashboardGridBackground(theme, {
              background: preset.background,
              gridBackground: preset.gridBackground,
            }) ?? preset.gridBackground;
          return (
            <button
              key={preset.label}
              type="button"
              className={`appearance-preset${isSelected ? " appearance-preset--selected" : ""}`}
              aria-label={preset.label}
              aria-pressed={isSelected}
              onClick={() => {
                onBackgroundChange(preset.background);
                onGridBackgroundChange(preset.gridBackground);
              }}
            >
              <span
                className="appearance-preset__swatch"
                aria-hidden="true"
                // The Default swatch is left unfilled (no gradient) so its
                // ring border alone reads as "no color", instead of showing
                // a gradient of the literal (invisible) "transparent" value.
                style={
                  isDefault
                    ? undefined
                    : {
                        background: `linear-gradient(to right, ${resolvedPresetBg} 50%, ${resolvedPresetGridBg} 50%)`,
                      }
                }
              />
              <span className="appearance-preset__label">{preset.label}</span>
            </button>
          );
        })}
      </div>
      <div className="dashboard-appearance-editor__fields">
        <label className="dashboard-appearance-editor__field">
          <span>Window background</span>
          <input
            type="color"
            value={getColorInputValue(background, dashboardAppearanceEditorFallback)}
            onChange={(event) => onBackgroundChange(event.target.value)}
            aria-label="Dashboard background color"
          />
        </label>
        <label className="dashboard-appearance-editor__field">
          <span>Grid background</span>
          <input
            type="color"
            value={getColorInputValue(gridBackground, dashboardGridAppearanceEditorFallback)}
            onChange={(event) => onGridBackgroundChange(event.target.value)}
            aria-label="Dashboard grid background color"
          />
        </label>
      </div>
    </>
  );
}
