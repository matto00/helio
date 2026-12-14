export const ASK_PANEL_FALLBACK_TITLE = "Ask about this panel";

/** HEL-2053: the ask drawer/sheet title. Names the panel (`Ask about "<title>"`); a blank or unknown title falls back to
 *  the label of the entry points. The full string is never shortened here: the clamp is visual (`ask.css`). */
export function askPanelTitle(panelTitle: string | null | undefined): string {
  const name = panelTitle?.trim();
  return name ? `Ask about "${name}"` : ASK_PANEL_FALLBACK_TITLE;
}
