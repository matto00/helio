// HEL-1859 D4: the pages whose URL carries a token or code. ONE list (tokenPages.json, also read by the CI check) drives
// the page's own referrer meta (useNoReferrer), the service-worker denylist (pwaConfig) and the tests that every page has a
// `no-referrer` hosting block. Adding a page means: one entry here, one block in firebase.json after the global one, and
// its pattern in shared-test-fixtures/csp-reports/route-patterns.json (as any new route needs). A test names the missing part.
import pages from "./tokenPages.json";

export interface TokenPage {
  /** Human name, used in test names. */
  name: string;
  /** The React Router path. */
  routePath: string;
  /** A sample of the real URL, token and all, as it reaches the host. */
  sampleUrl: string;
  /** `firebase.json` regex for the hosting block (an optional trailing slash). */
  hostingRegex: string;
  /** Workbox navigate-fallback denylist pattern: tolerates a query and a trailing slash. */
  denylistPattern: string;
}

export const TOKEN_PAGES: readonly TokenPage[] = pages;

export const tokenPageDenylist: RegExp[] = TOKEN_PAGES.map((p) => new RegExp(p.denylistPattern));
