/** The text contrast contract (WCAG AA body text), 4.5:1. The one definition: `panelReadableTones.ts` re-exports it and the
 *  e2e specs import it from here, a leaf module with no imports so a Playwright spec can load it without the app's config. */
export const CONTRACT_RATIO = 4.5;
