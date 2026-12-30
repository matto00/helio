// The words of a failed request of the source page's edit form and its column reads.

import { isAxiosError } from "axios";

/** The server's own reason, when the answer carried one. */
export function serverMessage(err: unknown): string | undefined {
  if (!isAxiosError(err)) return undefined;
  const data = err.response?.data as { message?: unknown; error?: unknown } | undefined;
  if (typeof data?.message === "string" && data.message) return data.message;
  if (typeof data?.error === "string" && data.error) return data.error;
  return undefined;
}

export function messageOf(err: unknown): string {
  return (
    serverMessage(err) ??
    (err instanceof Error && err.message ? err.message : "Failed to save the settings.")
  );
}
