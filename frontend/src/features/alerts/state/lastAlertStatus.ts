import { registerSessionReset } from "../../../shared/session/sessionReset";

// HEL-2348: the last status read, kept so a page opened soon after does not read it again. A count and two times, no
// alert content. Removed at sign-out, and never given to another user. Storage errors never surface.
const KEY = "helio.lastAlertStatus";

export interface LastAlertStatus {
  userId: string;
  unread: number;
  /** The server's time of the read. */
  asOf: string;
  /** This browser's clock at the read. */
  readAt: number;
}

function stored(): LastAlertStatus | null {
  try {
    const value = JSON.parse(window.localStorage.getItem(KEY) ?? "null") as Partial<
      Record<keyof LastAlertStatus, unknown>
    > | null;
    if (value === null) return null;
    const { userId, unread, asOf, readAt } = value;
    return typeof userId === "string" &&
      typeof unread === "number" &&
      typeof asOf === "string" &&
      Number.isFinite(Date.parse(asOf)) &&
      typeof readAt === "number"
      ? { userId, unread, asOf, readAt }
      : null;
  } catch {
    return null;
  }
}

/** This user's kept read, when it is less than `maxAgeMs` old and not from the future. */
export function readLastAlertStatus(userId: string, maxAgeMs: number): LastAlertStatus | null {
  const kept = stored();
  if (kept === null || kept.userId !== userId) return null;
  const age = Date.now() - kept.readAt;
  return age >= 0 && age < maxAgeMs ? kept : null;
}

export function writeLastAlertStatus(status: LastAlertStatus): void {
  try {
    window.localStorage.setItem(KEY, JSON.stringify(status));
  } catch {
    // Not kept: the next page reads again.
  }
}

/** The count after one of the user's own actions. The read keeps its time. */
export function updateLastAlertUnread(unread: number): void {
  const kept = stored();
  if (kept !== null) writeLastAlertStatus({ ...kept, unread });
}

export function clearLastAlertStatus(): void {
  try {
    window.localStorage.removeItem(KEY);
  } catch {
    // Unreadable storage holds nothing a later read could return.
  }
}

registerSessionReset("lastAlertStatus", { covers: [], reset: clearLastAlertStatus });
