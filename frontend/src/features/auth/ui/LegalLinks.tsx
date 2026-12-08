/**
 * Links to Helio's privacy policy and terms (HEL-1855), shown under the sign-in and sign-up forms. Plain anchors,
 * not router links: `/privacy` and `/terms` are static pages outside the SPA, so they need a full page load.
 */
export function LegalLinks() {
  return (
    <nav className="auth-legal" aria-label="Legal">
      <a href="/privacy">Privacy</a>
      <span aria-hidden="true">·</span>
      <a href="/terms">Terms</a>
    </nav>
  );
}
