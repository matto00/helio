// HEL-2171: the panel-list read (`GET /api/dashboards/:id/panels`) is paginated and newest first. The client asks for this many
// panels, which is the server's default page size today, so the list the grid shows is unchanged and the completeness rule
// below does not depend on a future change to that default.
export const PANEL_LIST_LIMIT = 200;

/** A read returned the whole list only when it came back with fewer panels than the page limit asked for. A full page may be
 *  a partial list, so a panel missing from it proves nothing. */
export function isCompletePanelList(panels: readonly unknown[]): boolean {
  return panels.length < PANEL_LIST_LIMIT;
}
