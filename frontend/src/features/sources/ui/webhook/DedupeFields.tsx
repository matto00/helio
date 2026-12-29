// HEL-609 D12: the key columns, which row to keep and the skip setting. Presentational: the add-source form and the source page's
// "Duplicates" group hold the values.

import "./DedupeFields.css";
import type { Ref } from "react";

import { FormField, SegmentedRadioGroup, Textarea, Toggle } from "../../../../shared/ui/index";
import type { WebhookSender } from "../../types/webhookRepeatText";
import { exampleKeyColumn, parseKeyColumns } from "../../types/webhookRowKey";
import type { WebhookRowKeep } from "../../types/webhookSourceConfig";

const KEEP_OPTIONS = [
  { value: "last", label: "Keep the newest row" },
  { value: "first", label: "Keep the first row" },
] as const;

const SKIP_HINTS: Record<WebhookSender, string> = {
  own: "A repeat is recognised by an Idempotency-Key header: send a new unique value (a UUID) with each delivery, and the same value when one is sent again.",
  github: "A repeat is recognised by GitHub's delivery id.",
  stripe: "A repeat is recognised by Stripe's event id.",
};

interface DedupeFieldsProps {
  idPrefix: string;
  sender: WebhookSender;
  /** The source's row path, which the example column is named under. */
  rowPath?: string;
  columnsText: string;
  onColumnsText: (text: string) => void;
  keep: WebhookRowKeep;
  onKeep: (keep: WebhookRowKeep) => void;
  skip: boolean;
  onSkip: (skip: boolean) => void;
  columnsError: string | null;
  columnsRef?: Ref<HTMLTextAreaElement>;
}

export function DedupeFields({
  idPrefix,
  sender,
  rowPath,
  columnsText,
  onColumnsText,
  keep,
  onKeep,
  skip,
  onSkip,
  columnsError,
  columnsRef,
}: DedupeFieldsProps) {
  const columnsId = `${idPrefix}-key-columns`;
  const skipHintId = `${idPrefix}-skip-hint`;
  const named = parseKeyColumns(columnsText).columns.length > 0;
  return (
    <div className="dedupe-fields">
      <FormField
        label="Key columns"
        optional
        htmlFor={columnsId}
        error={columnsError}
        errorId={`${columnsId}-error`}
        hint="Rows with the same values in these columns are the same row. One column name per line, as the source's columns are named."
        hintId={`${columnsId}-hint`}
      >
        <Textarea
          ref={columnsRef}
          id={columnsId}
          mono
          rows={2}
          value={columnsText}
          placeholder={exampleKeyColumn(sender, rowPath)}
          aria-invalid={columnsError ? true : undefined}
          aria-describedby={`${columnsId}-${columnsError ? "error" : "hint"}`}
          autoComplete="off"
          spellCheck={false}
          onChange={(e) => onColumnsText(e.target.value)}
        />
      </FormField>
      {named && (
        <SegmentedRadioGroup
          label="Which row to keep"
          options={KEEP_OPTIONS}
          value={keep}
          onChange={onKeep}
        />
      )}
      <div className="dedupe-fields__skip">
        <Toggle
          label="Skip repeated deliveries"
          checked={skip}
          onChange={onSkip}
          ariaDescribedBy={skipHintId}
        />
        <p id={skipHintId} className="dedupe-fields__hint">
          {SKIP_HINTS[sender]}
        </p>
      </div>
    </div>
  );
}
