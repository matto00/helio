// HEL-517: the app reads the unread alert count in the background (on opening, every 30 s, and after a run ends), so a
// test that records or counts requests would see it at unpredictable moments. Only this one read is background traffic;
// every other alert-inbox request follows from something the page did.

const BACKGROUND_READ_PATH = "/api/alert-inbox/status";

export function isBackgroundRead(method: string, url: string): boolean {
  return method === "GET" && new URL(url, "http://localhost").pathname === BACKGROUND_READ_PATH;
}
