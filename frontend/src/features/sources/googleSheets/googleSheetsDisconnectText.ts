// HEL-2331: what disconnecting Google Sheets does. Google ends the access for Helio's whole client at once, so it also ends it for other
// Helio accounts that use the same Google account; that is said beside the button, in Settings and in Add source.

export const GOOGLE_SHEETS_DISCONNECT_NOTE =
  "If you disconnect, other Helio accounts that use the same Google account lose access to Google Sheets too and must reconnect.";

/** Said after a disconnect that Google did not confirm. */
export const GOOGLE_SHEETS_UNCONFIRMED_END =
  "Helio deleted its copy of the access, but Google did not confirm that it ended. You can remove Helio in your Google Account, among the apps connected to it.";

export const GOOGLE_SHEETS_DISCONNECT_EFFECT = `Disconnecting removes Helio's access to your Google Sheets. ${GOOGLE_SHEETS_DISCONNECT_NOTE} Your Google Sheets sources stay, but they can't be read until you connect Google Sheets again. Rows already saved stay until you delete the pipeline or dataset that holds them.`;
