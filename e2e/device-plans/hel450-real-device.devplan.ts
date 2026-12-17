import { test } from "@playwright/test";
import { status } from "./hel450-support";

// HEL-450: the plan steps emulation cannot honestly run. Each is reported as skipped with a reason that starts
// `NEEDS-REAL-DEVICE:`; the owner runs them on a physical Android phone (Chrome) later, from the instructions below.
// Nothing here asserts anything, and no row is ever reported as passed.

const ROWS: [string, string][] = [
  [
    "Google OAuth round trip",
    "On the phone in Chrome open the preview URL, tap Continue with Google, pick an account, and confirm you land on /home signed in (the cookie jar is shared with the installed app on Android).",
  ],
  [
    "install prompt, Add to Home screen, WebAPK",
    "In Chrome open the menu: confirm Install app (or Add to Home screen) is offered, install it, and confirm the WebAPK appears in the app drawer. Note whether any in-app install button exists (the code wires no beforeinstallprompt handler).",
  ],
  [
    "standalone launch",
    "Launch from the home-screen icon: no browser chrome, no status-bar overlap, the nav works, back is never a trap, light/dark and accent are right.",
  ],
  [
    "icon and splash",
    "Confirm the launcher icon (maskable, no clipped edges) and the splash (name, background colour #f4f2ed) shown while the app starts, in the OS light and dark themes.",
  ],
  [
    "safe-area insets",
    "In the installed app on a phone with a gesture bar or cutout, rotate and confirm the bottom nav and top bar are not covered by system UI.",
  ],
  [
    "URL-bar collapse versus the 60dvh output cap",
    "In Chrome (not installed), open the all-kinds dashboard, scroll so the URL bar collapses and returns, and confirm the table and metric panels do not jump or get cut off.",
  ],
  [
    "Android back gesture in standalone",
    "In the installed app open a dashboard, a pipeline, then a sheet; use the system back gesture each time and confirm it returns to the previous screen and never exits early or traps.",
  ],
  [
    "real keyboard on login and form inputs",
    "Tap the email and password fields and the form panel inputs; confirm the keyboard does not hide the focused field or the submit button, and that closing it restores the layout.",
  ],
  [
    "real app backgrounding (layout-corruption check)",
    "Note the dashboard's stored xs layout (GET /api/dashboards), open it on the phone, switch to another app for several minutes, return, and re-read the layout: it must be byte-identical.",
  ],
  [
    "Chrome remote-debugging capture",
    "With the phone on USB and chrome://inspect open, capture the console and network of a full session and attach any error or 4xx/5xx.",
  ],
];

for (const [name, instructions] of ROWS) {
  // eslint-disable-next-line no-empty-pattern -- Playwright requires a destructured first argument
  test(`S11 NEEDS-REAL-DEVICE: ${name}`, async ({}, info) => {
    status(info, "NEEDS-REAL-DEVICE");
    info.annotations.push({ type: "instructions", description: instructions });
    test.skip(true, `NEEDS-REAL-DEVICE: ${name}`);
  });
}
