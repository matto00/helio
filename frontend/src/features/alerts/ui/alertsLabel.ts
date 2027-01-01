/** The accessible name of a control that leads to the inbox. */
export function alertsLabel(unread: number): string {
  return unread > 0 ? `Alerts, ${unread} unread` : "Alerts";
}
