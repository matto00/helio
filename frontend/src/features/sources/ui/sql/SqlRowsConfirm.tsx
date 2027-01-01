// HEL-2279: the question before an edit removes stored rows. Focus lands on Cancel, as on the webhook source's switch.

import { useEffect, useRef, type KeyboardEvent } from "react";

import { ConfirmInline } from "../../../../shared/ui/ConfirmInline";
import { SQL_SYNC_TEXT as TEXT } from "../../types/sqlSync";

interface SqlRowsConfirmProps {
  label: string;
  onConfirm: () => void;
  onCancel: () => void;
}

export function SqlRowsConfirm({ label, onConfirm, onCancel }: SqlRowsConfirmProps) {
  const ref = useRef<HTMLDivElement>(null);

  useEffect(() => {
    ref.current?.querySelector<HTMLButtonElement>(".ui-confirm-inline__cancel-btn")?.focus();
  }, []);

  function handleKeyDown(event: KeyboardEvent<HTMLDivElement>) {
    if (event.key === "Escape") {
      event.preventDefault();
      onCancel();
    }
  }

  return (
    <div ref={ref} onKeyDown={handleKeyDown}>
      <ConfirmInline
        label={label}
        confirmLabel={TEXT.removeAndSave}
        cancelLabel="Back to editing"
        onConfirm={onConfirm}
        onCancel={onCancel}
        ignoreRepeatClicks
      />
    </div>
  );
}
