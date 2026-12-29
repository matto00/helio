// HEL-606: a webhook source's sync mode, what it holds, what has been dropped, and the switch between the two modes. The switch changes no
// stored row; it asks first when rows are stored, and says what the next delivery will do to them.

import { useEffect, useRef, useState, type KeyboardEvent } from "react";

import { useAppDispatch } from "../../../../hooks/reduxHooks";
import { extractErrorMessage } from "../../../../services/extractErrorMessage";
import { InlineError } from "../../../../shared/chrome/InlineError";
import { ConfirmInline } from "../../../../shared/ui/index";
import {
  fetchWebhookTokenStatus,
  switchWebhookSyncMode,
} from "../../services/dataSourceServiceWebhook";
import { fetchSources } from "../../state/sourcesSlice";
import {
  WEBHOOK_CAP_NOTE,
  WEBHOOK_STORED_ROW_CAP,
  type WebhookStoredRows,
  type WebhookSyncMode,
  type WebhookTokenStatus,
} from "../../types/webhookSourceConfig";

/** HEL-609: what a switch to `replace` takes away besides rows; empty when neither setting is on. */
export function removedSettings(keyed: boolean, skip: boolean): string {
  if (keyed && skip) return "The row key is removed and repeated deliveries are no longer skipped.";
  if (keyed) return "The row key is removed.";
  return skip ? "Repeated deliveries are no longer skipped." : "";
}

function confirmText(to: WebhookSyncMode, stored: number, removed: string): string {
  if (stored === 0) return `Replace all rows? ${removed}`;
  const kept =
    stored === 1 ? "The 1 stored row stays" : `The ${stored.toLocaleString()} stored rows stay`;
  if (to === "incremental") {
    return `Add to the existing rows? ${kept}, and later deliveries add to them. Only the newest rows are kept, up to ${WEBHOOK_STORED_ROW_CAP.toLocaleString()}.`;
  }
  const question = `Replace all rows? ${kept} until the next delivery, which removes ${stored === 1 ? "it" : "them all"}.`;
  return removed ? `${question} ${removed}` : question;
}

interface WebhookStoredRowsPanelProps {
  sourceId: string;
  syncMode: WebhookSyncMode;
  stored: WebhookStoredRows;
  /** What a repeated delivery does, in the sender's words and under the source's settings (HEL-609). */
  repeatNote: string;
  /** What a switch to `replace` removes besides rows; empty when neither setting is on. */
  removed: string;
  /** False while the owner's `webhookSource` flag is off: the server refuses the switch. */
  canSwitch: boolean;
  /** Takes a status read again before a switch, so the page shows what it decided on. */
  onStatus: (status: WebhookTokenStatus) => void;
}

export function WebhookStoredRowsPanel({
  sourceId,
  syncMode,
  stored,
  repeatNote,
  removed,
  canSwitch,
  onStatus,
}: WebhookStoredRowsPanelProps) {
  const dispatch = useAppDispatch();
  // The stored row count being confirmed; `null` while nothing is asked.
  const [confirmCount, setConfirmCount] = useState<number | null>(null);
  const [saving, setSaving] = useState(false);
  // Reading the count before anything is asked or changed.
  const [checking, setChecking] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [focusTarget, setFocusTarget] = useState<"cancel" | "switch" | null>(null);
  const confirmRef = useRef<HTMLDivElement>(null);
  const switchRef = useRef<HTMLButtonElement>(null);
  const to: WebhookSyncMode = syncMode === "incremental" ? "replace" : "incremental";

  // The button and the confirmation replace each other, which would drop focus to the page: it is placed after the render.
  useEffect(() => {
    if (focusTarget === null || saving || checking) return;
    const element =
      focusTarget === "cancel"
        ? confirmRef.current?.querySelector<HTMLButtonElement>(".ui-confirm-inline__cancel-btn")
        : switchRef.current;
    element?.focus();
    setFocusTarget(null);
  }, [focusTarget, saving, checking]);

  async function apply() {
    setConfirmCount(null);
    setSaving(true);
    setError(null);
    try {
      await switchWebhookSyncMode(sourceId, to);
      await dispatch(fetchSources());
    } catch (err) {
      setError(extractErrorMessage(err, "Failed to change the setting."));
    } finally {
      setSaving(false);
      setFocusTarget("switch");
    }
  }

  // The count shown is that of the page load, and deliveries arrive while the page is open: whether to ask is decided by the count the
  // server has now. When it cannot be read, nothing is switched.
  async function ask() {
    setChecking(true);
    setError(null);
    try {
      const fresh = await fetchWebhookTokenStatus(sourceId);
      onStatus(fresh);
      const count = fresh.stored?.rowCount ?? stored.rowCount;
      setChecking(false);
      if (count === 0 && !(to === "replace" && removed)) {
        await apply();
        return;
      }
      setConfirmCount(count);
      setFocusTarget("cancel");
    } catch (err) {
      setError(extractErrorMessage(err, "Failed to read the stored rows."));
      setChecking(false);
      setFocusTarget("switch");
    }
  }

  function cancel() {
    setConfirmCount(null);
    setFocusTarget("switch");
  }

  function handleKeyDown(event: KeyboardEvent<HTMLDivElement>) {
    if (event.key === "Escape") {
      event.preventDefault();
      cancel();
    }
  }

  return (
    <div className="webhook-delivery__token" role="group" aria-label="Stored rows">
      <h5 className="eyebrow webhook-delivery__label">Stored rows</h5>
      <p className="webhook-delivery__text">
        <strong>
          {syncMode === "incremental" ? "Adds to the existing rows" : "Replaces all rows"}
        </strong>
        {` · Rows stored: ${stored.rowCount.toLocaleString()}`}
      </p>
      {stored.droppedRows > 0 && (
        <p className="webhook-delivery__text">
          {`${stored.droppedRows.toLocaleString()} older ${stored.droppedRows === 1 ? "row has" : "rows have"} been dropped`}
          {stored.lastDroppedAt &&
            `, the last on ${new Date(stored.lastDroppedAt).toLocaleString()}`}
          .
        </p>
      )}
      {syncMode === "incremental" && (
        <p className="webhook-delivery__text">
          {WEBHOOK_CAP_NOTE} {repeatNote}
        </p>
      )}
      {!canSwitch ? null : confirmCount !== null ? (
        <div ref={confirmRef} onKeyDown={handleKeyDown}>
          <ConfirmInline
            label={confirmText(to, confirmCount, to === "replace" ? removed : "")}
            confirmLabel="Change"
            confirmAriaLabel="Confirm change of sync mode"
            cancelAriaLabel="Cancel change of sync mode"
            onConfirm={() => void apply()}
            onCancel={cancel}
            ignoreRepeatClicks
          />
        </div>
      ) : (
        <button
          ref={switchRef}
          type="button"
          className="webhook-delivery__btn"
          disabled={saving || checking}
          onClick={() => void ask()}
        >
          {checking
            ? "Checking…"
            : saving
              ? "Changing…"
              : to === "incremental"
                ? "Add to the existing rows instead"
                : "Replace all rows instead"}
        </button>
      )}
      <InlineError error={error} variant="banner" />
    </div>
  );
}
