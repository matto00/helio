// HEL-2117: the ONE module that reads the raw `API_BASE_URL` (an ESLint `no-restricted-imports` entry enforces it).
// Everything else gets the API origin from `apiOrigin()` or builds a URL with `services/apiUrl.ts`.
//
// The specifier is deliberately "../config/env", not "./env": jest.config.cjs maps the RAW specifier `^.*/config/env$`
// to src/test/envMock.ts, and "./env" does not match, so it would load the real `import.meta` module (a ts-jest parse
// error) and bypass a test's `jest.mock("…/config/env")`.
import { API_BASE_URL } from "../config/env";

/** Drops every trailing `/`, so `https://api.x/` + `/api/...` can never produce `//api`. */
export function stripTrailingSlashes(value: string): string {
  return value.replace(/\/+$/, "");
}

/**
 * The API origin with no trailing slash (`""` in dev/e2e, where the Vite proxy serves `/api` same-origin). A FUNCTION, not
 * a load-time const, so tests that switch a mocked base between cases see the current value. `?? ""` tolerates a test
 * `config/env` factory that omits `API_BASE_URL` (ConnectMcpPage.test.tsx) yet still loads `httpClient`.
 */
export function apiOrigin(): string {
  return stripTrailingSlashes(API_BASE_URL ?? "");
}
