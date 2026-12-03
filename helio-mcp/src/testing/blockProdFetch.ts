/**
 * HEL-1561 -- jest setup (root `jest.config.cjs` `setupFiles`): wraps `globalThis.fetch` so a helio-mcp test
 * that reaches the production API host fails instead of sending a request. helio-mcp's default base URL is
 * production, so a test that forgets `HELIO_API_BASE_URL` would otherwise hit it.
 */

export const PRODUCTION_API_HOST = "api.helioapp.dev";

function hostOf(input: unknown): string | undefined {
  try {
    if (typeof input === "string") return new URL(input).hostname.toLowerCase();
    if (input instanceof URL) return input.hostname.toLowerCase();
    if (input && typeof (input as { url?: unknown }).url === "string") {
      return new URL((input as { url: string }).url).hostname.toLowerCase();
    }
  } catch {
    // not a parseable absolute URL: not the production host
  }
  return undefined;
}

const realFetch = globalThis.fetch;

globalThis.fetch = ((input: Parameters<typeof fetch>[0], init?: Parameters<typeof fetch>[1]) => {
  if (hostOf(input) === PRODUCTION_API_HOST) {
    return Promise.reject(
      new Error(
        `A helio-mcp test tried to fetch ${PRODUCTION_API_HOST} (the production API). Set HELIO_API_BASE_URL ` +
          "to a local or fake base URL in the test; no request was sent.",
      ),
    );
  }
  return realFetch(input, init);
}) as typeof fetch;
