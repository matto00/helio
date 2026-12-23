// HEL-1907 D8: the read-limit controls of the edit form: row cap and response-size limit for a REST source, plus its rate-limit tuning
// (how an engine read copes with a rate-limited API). Presentational over the edit form's text state; the rules (whole numbers, null on
// clear) live in `editSettings/editSourceSettings.ts` and the server range-checks every value (a 400 is shown on the form).

import { useId } from "react";

import { FormField } from "../../../../shared/ui/FormField";
import { Select } from "../../../../shared/ui/Select";
import { TextField } from "../../../../shared/ui/TextField";
import type { RateLimitState } from "../../editSettings/editSourceSettings";
import "./RestReadLimitsField.css";

interface IntegerFieldProps {
  label: string;
  value: string;
  hint?: string;
  placeholder?: string;
  error?: string;
  onChange: (value: string) => void;
}

/** One whole-number text control. Text, not `type=number`, so malformed input is shown as an error instead of silently read as empty. */
export function IntegerField({
  label,
  value,
  hint,
  placeholder,
  error,
  onChange,
}: IntegerFieldProps) {
  const id = useId();
  const errorId = `${id}-error`;
  const hintId = `${id}-hint`;
  return (
    <FormField
      label={label}
      htmlFor={id}
      optional
      hint={hint}
      error={error}
      errorId={errorId}
      hintId={hintId}
    >
      <TextField
        id={id}
        type="text"
        inputMode="numeric"
        value={value}
        placeholder={placeholder}
        aria-label={label}
        aria-invalid={error ? true : undefined}
        aria-describedby={error ? errorId : hint ? hintId : undefined}
        onChange={(e) => onChange(e.target.value)}
      />
    </FormField>
  );
}

const RETRY_503_OPTIONS = [
  { value: "", label: "Default (off)" },
  { value: "true", label: "On" },
  { value: "false", label: "Off" },
];

interface RestReadLimitsFieldProps {
  rowCap: string;
  maxResponseBytes: string;
  rateLimit: RateLimitState;
  errors: Record<string, string>;
  onRowCap: (value: string) => void;
  onMaxResponseBytes: (value: string) => void;
  onRateLimit: (next: RateLimitState) => void;
  /** HEL-2227: a Google Sheets source's rate limit is derived from its parameters, so its form offers the two limits only. */
  hideRateLimit?: boolean;
}

export function RestReadLimitsField({
  rowCap,
  maxResponseBytes,
  rateLimit,
  errors,
  onRowCap,
  onMaxResponseBytes,
  onRateLimit,
  hideRateLimit = false,
}: RestReadLimitsFieldProps) {
  const retryId = useId();
  const sub = (key: keyof RateLimitState) => (value: string) =>
    onRateLimit({ ...rateLimit, [key]: value });
  return (
    <fieldset className="rest-read-limits">
      <legend className="eyebrow rest-read-limits__legend">Read limits</legend>
      <IntegerField
        label="Row cap"
        value={rowCap}
        placeholder="1000"
        hint="Most rows a run reads from this source (1 to 25000). Leave empty for the default."
        error={errors.rowCap}
        onChange={onRowCap}
      />
      <IntegerField
        label="Max response bytes"
        value={maxResponseBytes}
        placeholder="8388608"
        hint="Largest single response body accepted (1 to 16777216). Leave empty for the server default."
        error={errors.maxResponseBytes}
        onChange={onMaxResponseBytes}
      />
      {!hideRateLimit && (
        <div className="rest-read-limits__rate">
          <span className="rest-read-limits__rate-title">Rate limit handling</span>
          <IntegerField
            label="Max retries"
            value={rateLimit.maxRetries}
            placeholder="3"
            error={errors["rateLimit.maxRetries"]}
            onChange={sub("maxRetries")}
          />
          <IntegerField
            label="Max wait seconds"
            value={rateLimit.maxWaitSeconds}
            placeholder="60"
            error={errors["rateLimit.maxWaitSeconds"]}
            onChange={sub("maxWaitSeconds")}
          />
          <IntegerField
            label="Min interval (ms)"
            value={rateLimit.minIntervalMs}
            placeholder="0"
            error={errors["rateLimit.minIntervalMs"]}
            onChange={sub("minIntervalMs")}
          />
          <FormField label="Retry on 503" htmlFor={retryId} optional>
            <Select
              id={retryId}
              value={rateLimit.retryOn503}
              options={RETRY_503_OPTIONS}
              onChange={sub("retryOn503")}
              ariaLabel="Retry on 503"
            />
          </FormField>
        </div>
      )}
    </fieldset>
  );
}
