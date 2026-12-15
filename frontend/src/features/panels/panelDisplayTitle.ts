// HEL-2134: the one display rule for a panel title. A stored title can be blank (an earlier import kept one), and every
// label built from it (heading, aria-label, tooltip, link text) goes through here so none comes out blank or odd.
// Editable title inputs keep the raw stored value instead.

export const UNTITLED_PANEL_TITLE = "Untitled panel";

export function panelDisplayTitle(title: string | null | undefined): string {
  const trimmed = title?.trim();
  return trimmed ? trimmed : UNTITLED_PANEL_TITLE;
}
