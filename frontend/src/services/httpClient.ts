import axios, { isAxiosError } from "axios";
import { apiOrigin } from "../config/apiOrigin";
import { CSRF_HEADER, CSRF_HEADER_VALUE } from "./csrfHeader";

// HEL-287 CodeQL #8: session identity moved from a bearer token in
// sessionStorage + a manual Authorization header to an HttpOnly cookie set
// by the backend. `withCredentials: true` sends/receives that cookie on
// every request (required since prod's frontend/backend are genuinely
// cross-site — see design.md D1). The custom header is the CSRF defense for
// state-changing requests once the cookie can be sent cross-site (design.md
// D4); harmless to send on GET.
export const httpClient = axios.create({
  baseURL: apiOrigin(),
  withCredentials: true,
  headers: {
    [CSRF_HEADER]: CSRF_HEADER_VALUE,
  },
});

/**
 * Wire up the global 401 interceptor. Must be called once after the Redux
 * store and router are available (i.e. in main.tsx).
 */
export function setupAuthInterceptor(
  dispatch: (a: { type: string }) => void,
  navigate: (s: string) => void,
): void {
  httpClient.interceptors.response.use(
    (response) => response,
    (error: unknown) => {
      if (isAxiosError(error) && error.response?.status === 401) {
        const url = error.config?.url ?? "";
        // Skip redirect loop on the rehydration call itself. HEL-702: also
        // skip every `/api/auth/mfa/*` call — a wrong TOTP/backup code
        // returns 401 there too (`ServiceError.Unauthorized`), but it's a
        // credential-proof failure, not "your session is invalid": the
        // caller may hold a fully valid session (enroll-confirm/regenerate/
        // disable re-auth) or have none yet (login-time verify). A global
        // logout + hard navigate here would blow away the on-page inline
        // error before the component can render it (design.md D7).
        // HEL-1857: also skip `/api/auth/google/start`. An older backend answers a signed-out start with 401 (the path
        // is unmatched and falls through to `authenticate`); the caller falls back to the legacy redirect, which a
        // sign-out plus an SPA navigation to /login here would race.
        /* eslint-disable no-restricted-syntax -- HEL-2117: substring checks on the request path, not a URL fetched */
        // HEL-1577: also skip `/api/auth/login`, where a 401 is a wrong password, not an ended session; the form shows it.
        if (
          !url.includes("/api/auth/me") &&
          !url.includes("/api/auth/login") &&
          !url.includes("/api/auth/mfa") &&
          !url.includes("/api/auth/google/start")
        ) {
          /* eslint-enable no-restricted-syntax */
          dispatch({ type: "auth/clearAuth" });
          navigate("/login");
        }
      }
      return Promise.reject(error);
    },
  );
}
