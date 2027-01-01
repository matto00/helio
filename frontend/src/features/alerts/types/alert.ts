export type AlertSeverity = "info" | "warning" | "critical";

export type AlertState = "firing" | "resolved" | "acknowledged" | "snoozed";

/** `asOf` is the server's time to ask from next, sent back exactly as received. */
export interface AlertInboxStatus {
  unread: number;
  unannounced: number;
  asOf: string;
}

/** A number, or `{value, baseline, ...}` for a rule that compares with a baseline. */
export type AlertValue = number | { value?: number; baseline?: number } | null;

export interface AlertInboxItem {
  eventId: string;
  ruleName: string;
  severity: AlertSeverity;
  state: AlertState;
  value: AlertValue;
  firedAt: string;
  deliveredAt: string;
  read: boolean;
  /** Absent when the caller can no longer read the Output. */
  output?: { id: string; name: string; pipelineId: string };
}

export interface AlertInboxList {
  items: AlertInboxItem[];
  nextCursor?: string;
}

/** The alerts handed to this tab to show a message about; nobody else gets them. */
export interface AlertClaim {
  count: number;
  severity?: AlertSeverity;
  ruleName?: string;
}
