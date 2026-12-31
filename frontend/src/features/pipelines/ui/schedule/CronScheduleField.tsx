// The cron expression field of PipelineScheduleDialog: input, presets, format hint and inline error.

import { InlineError } from "../../../../shared/chrome/InlineError";
import { TextField } from "../../../../shared/ui/TextField";
import { CRON_PRESETS } from "./PipelineScheduleDialogShared";

export function CronScheduleField({
  value,
  onChange,
  error,
}: {
  value: string;
  onChange: (expression: string) => void;
  error: string | null;
}) {
  return (
    <div className="pipeline-schedule-dialog__field">
      <label className="pipeline-schedule-dialog__label" htmlFor="schedule-cron">
        Cron expression
      </label>
      <TextField
        id="schedule-cron"
        mono
        placeholder="0 * * * *"
        value={value}
        onChange={(e) => onChange(e.target.value)}
        aria-label="Cron expression"
      />
      <div className="pipeline-schedule-dialog__preset-row">
        {CRON_PRESETS.map((preset) => (
          <button
            key={preset.label}
            type="button"
            className="pipeline-schedule-dialog__preset-btn"
            onClick={() => onChange(preset.expression)}
          >
            {preset.label}
          </button>
        ))}
      </div>
      <p className="pipeline-schedule-dialog__hint">
        5-field cron: minute hour day-of-month month day-of-week
      </p>
      <InlineError error={error} />
    </div>
  );
}
