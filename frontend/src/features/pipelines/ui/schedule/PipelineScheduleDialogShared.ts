export const INTERVAL_UNITS = [
  { value: "s", label: "Seconds" },
  { value: "m", label: "Minutes" },
  { value: "h", label: "Hours" },
  { value: "d", label: "Days" },
];

export const KIND_OPTIONS = [
  { value: "interval", label: "Interval" },
  { value: "cron", label: "Cron" },
];

// F-140: a handful of common cadences so most users never have to write raw
// cron syntax by hand.
export const CRON_PRESETS: { label: string; expression: string }[] = [
  { label: "Hourly", expression: "0 * * * *" },
  { label: "Daily", expression: "0 0 * * *" },
  { label: "Weekly", expression: "0 0 * * 0" },
  { label: "Monthly", expression: "0 0 1 * *" },
];

export const TIMEZONE_OPTIONS_ID = "pipeline-schedule-dialog-timezones";

// Matches the backend's `PipelineScheduleService.intervalPattern` shape (design D2).
export const INTERVAL_PATTERN = /^(\d+)(s|m|h|d)$/;

/** Used until `live-limits` answers, and if it cannot be read. */
export const DEFAULT_MIN_LIVE_SECONDS = 5;

/** An interval under one minute. `60s` and every `m`/`h`/`d` value are not live. */
export function isLiveInterval(expression: string): boolean {
  const match = INTERVAL_PATTERN.exec(expression);
  return match !== null && match[2] === "s" && Number(match[1]) < 60;
}

export function decomposeInterval(expression: string): {
  value: string;
  unit: string;
  raw: string;
} {
  const match = INTERVAL_PATTERN.exec(expression);
  if (match) {
    return { value: match[1], unit: match[2], raw: expression };
  }
  // Shouldn't happen — the backend rejects anything else — but fall back to an
  // empty number field with the raw expression preserved rather than silently
  // dropping data (design D2).
  return { value: "", unit: "m", raw: expression };
}
