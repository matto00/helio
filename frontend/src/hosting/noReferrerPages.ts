// Pages whose URL fragment holds a single-use token (HEL-1715 verification, HEL-1716 password reset). Each is delivered
// with `Referrer-Policy: no-referrer` in four places: `firebase.json` (one block per page), `shellRoutingPlugin` (dev and
// preview), `navigateFallbackDenylist` (the service worker must not answer it from the precache, which carries no
// header) and the page's own `<meta name="referrer">` (`useNoReferrer`). `noReferrerPages.test.ts` names what is missing.
// Plain TypeScript with no imports: `vite.config.ts` and the PWA config load it in Node.

export const NO_REFERRER_PAGES = ["/verify-email", "/reset-password"] as const;
