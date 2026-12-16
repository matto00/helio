// HEL-1716: the three password-reset calls. All are public (no session needed). `request` answers the same for every
// address, so the outcome says only that a request was made, never that mail was delivered or that an account exists.

import { isAxiosError } from "axios";

import { httpClient } from "../../../services/httpClient";

export type RequestOutcome =
  | { kind: "requested" }
  | { kind: "invalidEmail"; message: string }
  | { kind: "rateLimited"; message: string }
  | { kind: "unavailable"; message: string }
  | { kind: "failed"; message: string };

export type ConfirmOutcome =
  | { kind: "reset" }
  | { kind: "weakPassword"; message: string }
  | { kind: "expired" | "used" | "invalid"; message: string }
  | { kind: "failed"; message: string };

const REQUEST_FALLBACK = "Could not reach the server. Check your connection and try again.";
const CONFIRM_FALLBACK = "Could not reach the server. Check your connection and try again.";

function bodyOf(err: unknown): { status: number; message: string; code: string } {
  if (!isAxiosError(err) || err.response === undefined) return { status: 0, message: "", code: "" };
  const data = (err.response.data ?? {}) as Record<string, unknown>;
  return {
    status: err.response.status,
    message: typeof data.message === "string" ? data.message : "",
    code: typeof data.code === "string" ? data.code : "",
  };
}

/** `GET /api/auth/password-reset/availability`: whether this server can send email. `null` when the check itself fails. */
export async function getPasswordResetAvailability(): Promise<boolean | null> {
  try {
    const res = await httpClient.get<{ available?: unknown }>(
      "/api/auth/password-reset/availability",
    );
    return typeof res.data?.available === "boolean" ? res.data.available : null;
  } catch {
    return null;
  }
}

/** `POST /api/auth/password-reset/request` with `{email}`: `202 {status:"requested"}` for every well-formed address. */
export async function requestPasswordReset(email: string): Promise<RequestOutcome> {
  try {
    await httpClient.post("/api/auth/password-reset/request", { email });
    return { kind: "requested" };
  } catch (err: unknown) {
    const { status, message, code } = bodyOf(err);
    if (code === "EMAIL_UNAVAILABLE") return { kind: "unavailable", message };
    if (status === 429 && message !== "") return { kind: "rateLimited", message };
    if (status === 400 && message !== "") return { kind: "invalidEmail", message };
    return { kind: "failed", message: REQUEST_FALLBACK };
  }
}

/** `POST /api/auth/password-reset/confirm` with `{token, password}`: `200 {status:"reset"}` or a `400` (coded for a link). */
export async function confirmPasswordReset(
  token: string,
  password: string,
): Promise<ConfirmOutcome> {
  try {
    await httpClient.post("/api/auth/password-reset/confirm", { token, password });
    return { kind: "reset" };
  } catch (err: unknown) {
    const { status, message, code } = bodyOf(err);
    if (code === "RESET_LINK_EXPIRED") return { kind: "expired", message };
    if (code === "RESET_LINK_USED") return { kind: "used", message };
    if (code === "RESET_LINK_INVALID") return { kind: "invalid", message };
    if (status === 400 && message !== "") return { kind: "weakPassword", message };
    // HEL-837: a per-address 429 carries the wait in its message; the connection fallback would hide it.
    if (status === 429 && message !== "") return { kind: "failed", message };
    return { kind: "failed", message: CONFIRM_FALLBACK };
  }
}
