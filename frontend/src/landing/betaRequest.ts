import { apiUrl } from "../services/apiUrl";
import { CSRF_HEADER, CSRF_HEADER_VALUE } from "../services/csrfHeader";

export type BetaOutcome =
  | "success"
  | "signedOut"
  | "alreadyBeta"
  | "cooldown"
  | "unavailable"
  | "emailUnverified"
  | "error";

/**
 * `POST /api/beta-access/request`: authenticated, no body. Deliberately avoids `httpClient`, which pulls axios into
 * the landing bundle. The landing page shares the app's origin, so the session cookie rides along with `credentials`.
 */
export async function requestBeta(fetchImpl: typeof fetch = fetch): Promise<BetaOutcome> {
  let response: Response;
  try {
    response = await fetchImpl(apiUrl("/api/beta-access/request"), {
      method: "POST",
      credentials: "include",
      headers: { [CSRF_HEADER]: CSRF_HEADER_VALUE },
    });
  } catch {
    return "error";
  }
  switch (response.status) {
    case 204:
      return "success";
    case 401:
      return "signedOut";
    case 409:
      return "alreadyBeta";
    case 429:
      return "cooldown";
    case 503:
      return "unavailable";
    case 403:
      // HEL-1715: only the coded refusal means "verify your email"; any other 403 stays a generic error.
      return (await refusalCode(response)) === "EMAIL_UNVERIFIED" ? "emailUnverified" : "error";
    default:
      return "error";
  }
}

async function refusalCode(response: Response): Promise<string | null> {
  try {
    const body = (await response.json()) as { code?: unknown };
    return typeof body.code === "string" ? body.code : null;
  } catch {
    return null;
  }
}

export const BETA_MESSAGES: Record<Exclude<BetaOutcome, "signedOut">, string> = {
  success: "Request sent. We'll be in touch.",
  alreadyBeta: "Your account already has beta access.",
  cooldown: "You asked recently. Please try again later.",
  unavailable: "Beta requests aren't available right now.",
  emailUnverified: "Verify your email address first. Open Helio and use the banner to send a link.",
  error: "Something went wrong. Please try again.",
};
