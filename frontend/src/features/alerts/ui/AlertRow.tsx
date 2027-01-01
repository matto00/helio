import { Info, OctagonAlert, TriangleAlert, type LucideIcon } from "lucide-react";
import { Link } from "react-router-dom";

import { ICON_SIZE } from "../../../shared/ui/iconSize";
import { formatRelativeTime } from "../../../utils/formatRelativeTime";
import type { AlertInboxItem, AlertSeverity, AlertState, AlertValue } from "../types/alert";

const SEVERITY: Record<AlertSeverity, { word: string; icon: LucideIcon }> = {
  info: { word: "Info", icon: Info },
  warning: { word: "Warning", icon: TriangleAlert },
  critical: { word: "Critical", icon: OctagonAlert },
};

const STATE_WORDS: Record<AlertState, string> = {
  firing: "Still firing",
  resolved: "Resolved",
  acknowledged: "Acknowledged",
  snoozed: "Snoozed",
};

const numberText = (n: number) => n.toLocaleString("en-US", { maximumFractionDigits: 4 });

export function alertValueText(value: AlertValue): string | null {
  if (typeof value === "number") return `Value ${numberText(value)}`;
  if (typeof value?.value !== "number") return null;
  const base = `Value ${numberText(value.value)}`;
  return typeof value.baseline === "number"
    ? `${base}, compared with ${numberText(value.baseline)}`
    : base;
}

interface AlertRowProps {
  item: AlertInboxItem;
  onRead: (item: AlertInboxItem) => void;
  onDismiss: (item: AlertInboxItem) => void;
}

export function AlertRow({ item, onRead, onDismiss }: AlertRowProps) {
  const severity = SEVERITY[item.severity];
  const SeverityIcon = severity.icon;
  const nameId = `alert-name-${item.eventId}`;
  const value = alertValueText(item.value);
  return (
    <li className={item.read ? "alert-row" : "alert-row alert-row--unread"} tabIndex={-1}>
      <span className="alert-row__dot" aria-hidden="true" />
      <div className="alert-row__body">
        <div className="alert-row__head">
          <span className={`alert-row__severity alert-row__severity--${item.severity}`}>
            <SeverityIcon size={ICON_SIZE.sm} aria-hidden="true" />
            {severity.word}
          </span>
          {!item.read && <span className="sr-only">Unread</span>}
          {item.output ? (
            <Link
              id={nameId}
              className="alert-row__name alert-row__name--link"
              to={`/pipelines/${item.output.pipelineId}?outputId=${item.output.id}`}
              onClick={() => {
                if (!item.read) onRead(item);
              }}
            >
              {item.ruleName}
            </Link>
          ) : (
            <span id={nameId} className="alert-row__name">
              {item.ruleName}
            </span>
          )}
        </div>
        <p className="alert-row__meta">
          {value !== null && <span>{value}</span>}
          <span>{STATE_WORDS[item.state]}</span>
          <time dateTime={item.deliveredAt} title={new Date(item.deliveredAt).toLocaleString()}>
            {formatRelativeTime(item.deliveredAt)}
          </time>
        </p>
      </div>
      <div className="alert-row__actions">
        {!item.read && (
          <button
            type="button"
            className="alerts-page__button"
            aria-describedby={nameId}
            onClick={(event) => {
              // The button goes. The row takes the focus, so a second Enter does nothing (not Dismiss).
              event.currentTarget.closest("li")?.focus();
              onRead(item);
            }}
          >
            Mark as read
          </button>
        )}
        <button
          type="button"
          className="alerts-page__button"
          aria-describedby={nameId}
          data-alert-dismiss={item.eventId}
          onClick={() => onDismiss(item)}
        >
          Dismiss
        </button>
      </div>
    </li>
  );
}
