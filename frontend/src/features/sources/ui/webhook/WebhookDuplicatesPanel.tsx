// HEL-609 D11, D12: the row key and the skip setting of a source that adds rows, what they left out, and the edit of both. Saving
// removes no stored row.

import { useEffect, useRef, useState, type FormEvent, type KeyboardEvent } from "react";

import { useAppDispatch } from "../../../../hooks/reduxHooks";
import { extractErrorMessage } from "../../../../services/extractErrorMessage";
import { InlineError } from "../../../../shared/chrome/InlineError";
import {
  fetchWebhookTokenStatus,
  saveWebhookDedupeSettings,
} from "../../services/dataSourceServiceWebhook";
import { fetchSources } from "../../state/sourcesSlice";
import { columnsWithoutValue, keyColumnNotice } from "../../types/webhookKeyColumnNotice";
import { repeatText, type WebhookSender } from "../../types/webhookRepeatText";
import { parseKeyColumns } from "../../types/webhookRowKey";
import type {
  WebhookRowKeep,
  WebhookRowKey,
  WebhookTokenStatus,
} from "../../types/webhookSourceConfig";
import { DedupeFields } from "./DedupeFields";

const counted = (n: number, one: string, many: string) =>
  `${n.toLocaleString()} ${n === 1 ? one : many}`;

interface Draft {
  columnsText: string;
  keep: WebhookRowKeep;
  skip: boolean;
}

interface WebhookDuplicatesPanelProps {
  sourceId: string;
  sender: WebhookSender;
  rootSelector?: string;
  rowKey?: WebhookRowKey;
  skip: boolean;
  status: WebhookTokenStatus;
  /** False while the owner's `webhookSource` flag is off: the server refuses the change. */
  canEdit: boolean;
  onStatus: (status: WebhookTokenStatus) => void;
}

/** What each count that is not zero says, for the settings that are on. */
function countLines(status: WebhookTokenStatus, keyed: boolean, skip: boolean): string[] {
  const c = status.dedupe;
  if (!c) return [];
  const lines: [boolean, number, string][] = [
    [keyed, c.leftOutRows, counted(c.leftOutRows, "row left out", "rows left out")],
    [keyed, c.replacedRows, counted(c.replacedRows, "row replaced", "rows replaced")],
    [keyed, c.rowsWithoutKey, counted(c.rowsWithoutKey, "row had no key", "rows had no key")],
    [
      skip,
      c.repeatedDeliveries,
      counted(c.repeatedDeliveries, "delivery skipped", "deliveries skipped"),
    ],
    [
      skip,
      c.deliveriesWithoutId,
      counted(c.deliveriesWithoutId, "delivery had no id", "deliveries had no id"),
    ],
  ];
  return lines.filter(([on, n]) => on && n > 0).map(([, , line]) => line);
}

export function WebhookDuplicatesPanel({
  sourceId,
  sender,
  rootSelector,
  rowKey,
  skip,
  status,
  canEdit,
  onStatus,
}: WebhookDuplicatesPanelProps) {
  const dispatch = useAppDispatch();
  const [draft, setDraft] = useState<Draft | null>(null);
  const [columnsError, setColumnsError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const focusTarget = useRef<"columns" | "edit" | null>(null);
  const columnsRef = useRef<HTMLTextAreaElement>(null);
  const editRef = useRef<HTMLButtonElement>(null);

  // The button and the fields replace each other, which would drop focus to the page: it is placed after the render.
  useEffect(() => {
    if (focusTarget.current === null) return;
    (focusTarget.current === "columns" ? columnsRef : editRef).current?.focus();
    focusTarget.current = null;
  }, [draft]);

  function edit() {
    setDraft({
      columnsText: rowKey?.columns.join("\n") ?? "",
      keep: rowKey?.keep ?? "last",
      skip,
    });
    setColumnsError(null);
    setError(null);
    focusTarget.current = "columns";
  }

  function close() {
    setDraft(null);
    focusTarget.current = "edit";
  }

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (draft === null || saving) return;
    const { columns, problem } = parseKeyColumns(draft.columnsText);
    setColumnsError(problem);
    if (problem) return;
    setSaving(true);
    setError(null);
    try {
      await saveWebhookDedupeSettings(sourceId, {
        rowKey: columns.length > 0 ? { columns, keep: draft.keep } : null,
        skipRepeatedDeliveries: draft.skip,
      });
    } catch (err) {
      setError(extractErrorMessage(err, "Failed to save the settings."));
      setSaving(false);
      return;
    }
    // Saved: a status that cannot be read again only leaves the old counts on screen.
    try {
      onStatus(await fetchWebhookTokenStatus(sourceId));
    } catch {
      // The old counts stay; a column the saved key no longer has is not named.
    }
    await dispatch(fetchSources());
    setSaving(false);
    close();
  }

  function handleKeyDown(event: KeyboardEvent<HTMLFormElement>) {
    if (event.key === "Escape") {
      event.preventDefault();
      close();
    }
  }

  const since = status.dedupe?.repeatsKnownSince;
  const missing = columnsWithoutValue(status.dedupe?.keyColumnsWithoutValue, rowKey);
  // With a key column that has never had a value, no new row is compared with a stored one, whichever row is kept.
  const nothingCompared = missing.length > 0;
  // A delivery from before the setting was on is not recognised, so it goes by the key, if rows are compared by one.
  const earlierRepeat =
    rowKey === undefined || nothingCompared
      ? "is added again."
      : rowKey.keep === "last"
        ? "replaces the rows with the same key, which can put an older state back."
        : "is left out if its keys are still stored.";
  const draftNames = draft ? parseKeyColumns(draft.columnsText).columns : [];
  // Under other columns than the saved ones, whether each will have a value cannot be judged before they are saved.
  const draftAddsAll = nothingCompared && draftNames.join("\n") === rowKey?.columns.join("\n");
  const draftKeep = draftNames.length > 0 && !draftAddsAll ? draft?.keep : undefined;

  return (
    <div className="webhook-delivery__token" role="group" aria-label="Duplicates">
      <h5 className="eyebrow webhook-delivery__label">Duplicates</h5>
      {draft === null ? (
        <>
          <p className="webhook-delivery__text webhook-delivery__keys">
            <strong>{rowKey ? `Key columns: ${rowKey.columns.join(", ")}` : "No row key"}</strong>
            {rowKey && ` · Keeps the ${rowKey.keep === "last" ? "newest" : "first"} row`}
          </p>
          <p className="webhook-delivery__text">
            {skip ? "Repeated deliveries are skipped." : "Repeated deliveries are not skipped."}
          </p>
          {countLines(status, rowKey !== undefined, skip).map((line) => (
            <p key={line} className="webhook-delivery__text">
              {line}
            </p>
          ))}
          {rowKey && missing.length > 0 && (
            <div className="webhook-delivery__notice">
              <p className="webhook-delivery__text webhook-delivery__keys">
                {keyColumnNotice(missing, rowKey)}
              </p>
            </div>
          )}
          {skip && since && (
            <p className="webhook-delivery__text">
              Repeats are recognised from {new Date(since).toLocaleString()}. A repeat of an earlier
              delivery {earlierRepeat}
            </p>
          )}
          {canEdit && (
            <button ref={editRef} type="button" className="webhook-delivery__btn" onClick={edit}>
              Edit duplicate settings
            </button>
          )}
        </>
      ) : (
        <form
          className="webhook-delivery__edit"
          noValidate
          onSubmit={(e) => void save(e)}
          onKeyDown={handleKeyDown}
        >
          <DedupeFields
            idPrefix={`webhook-${sourceId}`}
            sender={sender}
            rowPath={rootSelector}
            columnsText={draft.columnsText}
            onColumnsText={(columnsText) => {
              setDraft({ ...draft, columnsText });
              setColumnsError(null);
            }}
            keep={draft.keep}
            onKeep={(keep) => setDraft({ ...draft, keep })}
            skip={draft.skip}
            onSkip={(next) => setDraft({ ...draft, skip: next })}
            columnsError={columnsError}
            columnsRef={columnsRef}
          />
          <p className="webhook-delivery__text">{repeatText(sender, draftKeep, draft.skip)}</p>
          <p className="webhook-delivery__text">
            Changing these removes no stored row.
            {draftKeep !== undefined && " New rows are compared with the stored ones."}
            {draft.skip && !skip && " Deliveries received before now are not recognised."}
            {!draft.skip && skip && " The remembered delivery ids are forgotten."}
          </p>
          <div className="webhook-delivery__actions">
            <button
              type="submit"
              className="webhook-delivery__btn webhook-delivery__btn--primary"
              disabled={saving}
            >
              {saving ? "Saving…" : "Save"}
            </button>
            <button type="button" className="webhook-delivery__btn" onClick={close}>
              Cancel
            </button>
          </div>
        </form>
      )}
      <InlineError error={error} variant="banner" />
    </div>
  );
}
