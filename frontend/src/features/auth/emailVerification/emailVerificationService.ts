// HEL-1715: the two email-verification calls. `confirm` is public (the page POSTs it only when the user presses
// the button); `send` mails the signed-in user's own stored address (no body, so no address can be chosen here).

import { isAxiosError } from "axios";

import { httpClient } from "../../../services/httpClient";

export type SendLinkOutcome =
  | { kind: "accepted" }
  | { kind: "alreadyVerified"; message: string }
  | { kind: "rateLimited"; message: string; retryAfterSeconds: number | null }
  | { kind: "unavailable"; message: string }
  | { kind: "rejected"; message: string }
  | { kind: "unknown"; message: string }
  | { kind: "failed"; message: string };

export type ConfirmOutcome =
  | { kind: "verified" }
  | { kind: "expired" | "used" | "invalid"; message: string }
  | { kind: "failed"; message: string };

const SEND_FALLBACK = "Could not request a verification link. Please try again.";
const CONFIRM_FALLBACK = "Could not reach the server. Check your connection and try again.";

function bodyOf(err: unknown): { status: number; message: string; code: string; retry: string } {
  if (!isAxiosError(err) || err.response === undefined) {
    return { status: 0, message: "", code: "", retry: "" };
  }
  const data = (err.response.data ?? {}) as Record<string, unknown>;
  const retry = err.response.headers?.["retry-after"];
  return {
    status: err.response.status,
    message: typeof data.message === "string" ? data.message : "",
    code: typeof data.code === "string" ? data.code : "",
    retry: typeof retry === "string" ? retry : "",
  };
}

/** `POST /api/auth/email-verification/send`: `204` accepted; every refusal is coded (`schemas/auth/auth-error-response.schema.json`). */
export async function sendVerificationLink(): Promise<SendLinkOutcome> {
  try {
    await httpClient.post("/api/auth/email-verification/send");
    return { kind: "accepted" };
  } catch (err: unknown) {
    const { status, message, code, retry } = bodyOf(err);
    const text = message || SEND_FALLBACK;
    if (code === "ALREADY_VERIFIED") return { kind: "alreadyVerified", message: text };
    if (code === "VERIFICATION_RATE_LIMITED") {
      const seconds = Number.parseInt(retry, 10);
      return {
        kind: "rateLimited",
        message: text,
        retryAfterSeconds: Number.isFinite(seconds) && seconds > 0 ? seconds : null,
      };
    }
    if (code === "EMAIL_UNAVAILABLE") return { kind: "unavailable", message: text };
    if (code === "EMAIL_SEND_REJECTED") return { kind: "rejected", message: text };
    if (code === "EMAIL_SEND_UNKNOWN") return { kind: "unknown", message: text };
    return { kind: "failed", message: status === 0 ? SEND_FALLBACK : text };
  }
}

/** `POST /api/auth/email-verification/confirm` with `{token}`: `200 {status:"verified"}` or a coded `400`. */
export async function confirmEmailVerification(token: string): Promise<ConfirmOutcome> {
  try {
    await httpClient.post("/api/auth/email-verification/confirm", { token });
    return { kind: "verified" };
  } catch (err: unknown) {
    const { status, message, code } = bodyOf(err);
    if (code === "VERIFICATION_LINK_EXPIRED") return { kind: "expired", message };
    if (code === "VERIFICATION_LINK_USED") return { kind: "used", message };
    if (code === "VERIFICATION_LINK_INVALID") return { kind: "invalid", message };
    // HEL-837: a per-address 429 carries the wait in its message; the connection fallback would hide it.
    if (status === 429 && message !== "") return { kind: "failed", message };
    return { kind: "failed", message: CONFIRM_FALLBACK };
  }
}
