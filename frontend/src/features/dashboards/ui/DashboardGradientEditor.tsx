import { DASHBOARD_GRADIENT_PRESETS } from "../../../theme/theme";
import { resolveGradientImage } from "../../../theme/dashboardCanvas";
import { useTheme } from "../../../theme/ThemeProvider";
import { Select } from "../../../shared/ui/Select";
import { GRADIENT_DIRECTIONS, type GradientDirection } from "../types/dashboard";

// HEL-2029 D7: the gradient controls of the dashboard appearance editor: presets, two or three colour stops, a direction.

export interface GradientDraft {
  stops: string[];
  direction: GradientDirection;
}

const DIRECTION_LABELS: Record<GradientDirection, string> = {
  "to-bottom": "Top to bottom",
  "to-right": "Left to right",
  "to-bottom-right": "Diagonal down",
  "to-top-right": "Diagonal up",
  radial: "Radial",
};

export function DashboardGradientEditor({
  draft,
  onChange,
}: {
  draft: GradientDraft;
  onChange: (draft: GradientDraft) => void;
}) {
  const { theme } = useTheme();
  const setStop = (index: number, value: string) =>
    onChange({ ...draft, stops: draft.stops.map((stop, i) => (i === index ? value : stop)) });

  return (
    <div className="dashboard-appearance-editor__gradient">
      <div
        className="dashboard-appearance-editor__presets"
        role="group"
        aria-label="Gradient presets"
      >
        {DASHBOARD_GRADIENT_PRESETS.map((preset) => (
          <button
            key={preset.label}
            type="button"
            className="appearance-preset"
            aria-label={`Gradient preset: ${preset.label}`}
            onClick={() => onChange({ stops: [...preset.stops], direction: preset.direction })}
          >
            <span
              className="appearance-preset__swatch"
              aria-hidden="true"
              style={{ background: resolveGradientImage(theme, preset.stops, preset.direction) }}
            />
            <span className="appearance-preset__label">{preset.label}</span>
          </button>
        ))}
      </div>
      <div className="dashboard-appearance-editor__fields">
        {draft.stops.map((stop, index) => (
          <label key={index} className="dashboard-appearance-editor__field">
            <span>Stop {index + 1}</span>
            <input
              type="color"
              value={stop}
              onChange={(event) => setStop(index, event.target.value.toLowerCase())}
              aria-label={`Gradient stop ${index + 1} color`}
            />
          </label>
        ))}
        {draft.stops.length === 2 ? (
          <button
            type="button"
            className="dashboard-appearance-editor__stop-button"
            aria-label="Add third gradient stop"
            onClick={() => onChange({ ...draft, stops: [...draft.stops, draft.stops[1]] })}
          >
            Add stop
          </button>
        ) : (
          <button
            type="button"
            className="dashboard-appearance-editor__stop-button"
            aria-label="Remove third gradient stop"
            onClick={() => onChange({ ...draft, stops: draft.stops.slice(0, 2) })}
          >
            Remove stop
          </button>
        )}
      </div>
      <div className="dashboard-appearance-editor__field">
        <span>Direction</span>
        <Select
          value={draft.direction}
          ariaLabel="Gradient direction"
          options={GRADIENT_DIRECTIONS.map((direction) => ({
            value: direction,
            label: DIRECTION_LABELS[direction],
          }))}
          onChange={(value) => onChange({ ...draft, direction: value as GradientDirection })}
        />
      </div>
    </div>
  );
}
