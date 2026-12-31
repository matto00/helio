// HEL-2279: what an incremental SQL source holds, on its page, and "Start over". The button and its confirmation follow the webhook
// source's "Stored rows" group: the count is read again before it asks, and focus is placed after the render.

import { useEffect, useRef, useState, type KeyboardEvent } from "react";

import "../webhook/WebhookDeliverySection.css";
import { extractErrorMessage } from "../../../../services/extractErrorMessage";
import { InlineError } from "../../../../shared/chrome/InlineError";
import { ConfirmInline } from "../../../../shared/ui/index";
import { startSqlSourceOver } from "../../services/sqlSyncService";
import type { SqlSource } from "../../types/dataSource";
import { SQL_SYNC_TEXT as TEXT, startOverConfirm, type SqlSyncState } from "../../types/sqlSync";
import { useSqlSyncState } from "./useSqlSyncState";

function Lines({ state, column }: { state: SqlSyncState; column: string }) {
  return (
    <>
      <p className="webhook-delivery__text">
        <strong>{TEXT.newRows}</strong>
        {` · Rows stored: ${state.storedRows.toLocaleString()}`}
      </p>
      {state.droppedRows > 0 && (
        <p className="webhook-delivery__text">
          {`${state.droppedRows.toLocaleString()} older ${state.droppedRows === 1 ? "row has" : "rows have"} been dropped`}
          {state.lastDroppedAt && `, the last on ${new Date(state.lastDroppedAt).toLocaleString()}`}
          .
        </p>
      )}
      {state.lastValue === undefined ? (
        <p className="webhook-delivery__text">{TEXT.nothingStored}</p>
      ) : (
        <p className="webhook-delivery__text webhook-delivery__keys">
          {`New rows are found by "${column}". Last value: ${state.lastValue}.`}
        </p>
      )}
      {state.lastSyncedAt && (
        <p className="webhook-delivery__text">
          {`Last read: ${new Date(state.lastSyncedAt).toLocaleString()}`}
        </p>
      )}
      {state.moreRowsWaiting && <p className="webhook-delivery__text">{TEXT.moreWaiting}</p>}
      {state.olderRowsUnread && <p className="webhook-delivery__text">{TEXT.olderUnread}</p>}
    </>
  );
}

interface SqlStoredRowsPanelProps {
  source: SqlSource;
  /** The rows were removed: anything read before is stale. */
  onStartedOver?: () => void;
}

export function SqlStoredRowsPanel({ source, onStartedOver }: SqlStoredRowsPanelProps) {
  const { state, error: readError, reload } = useSqlSyncState(source);
  // The stored row count being confirmed; `null` while nothing is asked.
  const [confirmCount, setConfirmCount] = useState<number | null>(null);
  const [busy, setBusy] = useState<"checking" | "removing" | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [focusTarget, setFocusTarget] = useState<"cancel" | "button" | null>(null);
  const groupRef = useRef<HTMLElement>(null);
  const confirmRef = useRef<HTMLDivElement>(null);
  const buttonRef = useRef<HTMLButtonElement>(null);
  const column = state?.cursorColumn ?? source.config.cursorColumn ?? "";
  const removable = state !== null && (state.storedRows > 0 || state.lastValue !== undefined);

  // The button and the confirmation replace each other, which would drop focus to the page: it is placed after the render. Once
  // nothing is left to remove there is no button, and the group takes it.
  useEffect(() => {
    if (focusTarget === null || busy !== null) return;
    const element =
      focusTarget === "cancel"
        ? confirmRef.current?.querySelector<HTMLButtonElement>(".ui-confirm-inline__cancel-btn")
        : (buttonRef.current ?? groupRef.current);
    element?.focus();
    setFocusTarget(null);
  }, [focusTarget, busy]);

  async function ask() {
    setBusy("checking");
    setError(null);
    try {
      const fresh = await reload();
      setConfirmCount(fresh.storedRows);
      setFocusTarget("cancel");
    } catch (err) {
      setError(extractErrorMessage(err, TEXT.readFailed));
      setFocusTarget("button");
    } finally {
      setBusy(null);
    }
  }

  async function apply() {
    setConfirmCount(null);
    setBusy("removing");
    setError(null);
    try {
      await startSqlSourceOver(source.id);
      onStartedOver?.();
      await reload();
    } catch (err) {
      setError(extractErrorMessage(err, TEXT.startOverFailed));
    } finally {
      setBusy(null);
      setFocusTarget("button");
    }
  }

  function cancel() {
    setConfirmCount(null);
    setFocusTarget("button");
  }

  function handleKeyDown(event: KeyboardEvent<HTMLDivElement>) {
    if (event.key === "Escape") {
      event.preventDefault();
      cancel();
    }
  }

  return (
    <section
      ref={groupRef}
      className="webhook-delivery"
      aria-label={TEXT.storedTitle}
      tabIndex={-1}
    >
      <h4 className="eyebrow source-detail-panel__section-title">{TEXT.storedTitle}</h4>
      {state && <Lines state={state} column={column} />}
      {confirmCount !== null ? (
        <div ref={confirmRef} onKeyDown={handleKeyDown}>
          <ConfirmInline
            label={startOverConfirm(confirmCount)}
            confirmLabel={TEXT.startOver}
            confirmAriaLabel="Confirm start over"
            cancelAriaLabel="Cancel start over"
            onConfirm={() => void apply()}
            onCancel={cancel}
            ignoreRepeatClicks
          />
        </div>
      ) : removable ? (
        <div className="webhook-delivery__actions">
          <button
            ref={buttonRef}
            type="button"
            className="webhook-delivery__btn"
            disabled={busy !== null}
            onClick={() => void ask()}
          >
            {busy === "checking" ? "Checking…" : TEXT.startOver}
          </button>
        </div>
      ) : null}
      <InlineError error={error ?? readError} variant="banner" />
    </section>
  );
}
