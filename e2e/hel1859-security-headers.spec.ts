import fs from "node:fs";
import path from "node:path";

import { expect, test } from "@playwright/test";

import { effectiveHeaders } from "../scripts/lib/hosting-headers.cjs";
import { recordViolations, settle } from "./support/cspViolations";

// HEL-1859 -- the production build served with the headers firebase.json configures (`vite preview` sends them, with the
// API origin swapped for this run's backend). All `@prod-build`: the dev server sends only a Referrer-Policy.
//   1. every route type's response headers equal the effective headers of firebase.json (so removing or changing a header
//      in the config or in the preview plugin fails here);
//   2. the violation recorder is failable: an unhashed inline script and an unlisted connect target ARE recorded;
//   3. the public pages and the token pages raise no policy violation, in both colour schemes where markup differs;
//   4. reports really arrive at the API origin, cross-origin, from a normal page and from a `no-referrer` page (whose
//      no-cors POST carries `Origin: null`), and the backend answers 204 (a 403 would mean `cors(...)` rejected it).
// No request leaves the machine: the page's remote image host is `.example.test` and answered by a route.

const BACKEND_PORT = process.env.BACKEND_PORT ?? "8080";
const HOSTING = (
  JSON.parse(fs.readFileSync(path.resolve(__dirname, "../frontend/firebase.json"), "utf8")) as {
    hosting: Parameters<typeof effectiveHeaders>[0];
  }
).hosting;
const swap = (v: string) =>
  v.split("https://api.helioapp.dev").join(`http://localhost:${BACKEND_PORT}`);

const ROUTES = [
  "/",
  "/home",
  "/dashboards/abc",
  "/dashboards/abc/panels",
  "/verify-email",
  "/reset-password",
  "/forgot-password",
  "/connectors/complete",
  "/auth/callback",
  "/connect/mcp",
  "/privacy",
  "/terms",
  "/sw.js",
];

test.describe("HEL-1859 security headers on the production build", () => {
  test(
    "every route type carries the headers firebase.json configures",
    { tag: "@prod-build" },
    async ({ request }) => {
      const landing = await (await request.get("/")).text();
      const asset = /\/assets\/[^"']+\.js/.exec(landing)?.[0];
      expect(asset, "the landing page references a hashed asset").toBeDefined();
      for (const route of [...ROUTES, asset as string]) {
        const res = await request.get(route, { headers: { accept: "text/html" } });
        const want = effectiveHeaders(HOSTING, route);
        expect(
          Object.keys(want).length,
          `${route}: firebase.json configures headers`,
        ).toBeGreaterThanOrEqual(5);
        for (const [key, value] of Object.entries(want))
          expect(res.headers()[key], `${route}: ${key}`).toBe(swap(value));
      }
      const share = await request.get("/dashboards/abc/panels?token=t", {
        headers: { accept: "text/html" },
      });
      expect(share.headers()["referrer-policy"]).toBe("no-referrer");
      expect(
        (await request.get("/home", { headers: { accept: "text/html" } })).headers()[
          "referrer-policy"
        ],
      ).toBe("strict-origin-when-cross-origin");
    },
  );

  test(
    "the violation recorder catches an unhashed inline script and an unlisted connect target",
    { tag: "@prod-build" },
    async ({ page }) => {
      const rec = await recordViolations(page);
      await page.goto("/login");
      await settle(page);
      rec.expectNone("the login page");
      await page.evaluate(() => {
        const s = document.createElement("script");
        s.textContent = "window.__injected = 1;";
        document.head.append(s);
        void fetch("https://not-listed.example.test/x").catch(() => undefined);
      });
      await expect.poll(() => rec.all.map((v) => v.directive).join(" ")).toMatch(/script-src/);
      await expect.poll(() => rec.all.map((v) => v.directive).join(" ")).toMatch(/connect-src/);
      expect(() => rec.expectNone("after the injection")).toThrow(/policy violation/);
    },
  );

  for (const scheme of ["light", "dark"] as const) {
    test(
      `public and token pages raise no violation (${scheme})`,
      { tag: "@prod-build" },
      async ({ page }) => {
        test.setTimeout(90_000);
        await page.emulateMedia({ colorScheme: scheme });
        const rec = await recordViolations(page);
        const pages = [
          "/",
          "/privacy",
          "/terms",
          "/login",
          "/register",
          "/connect/mcp",
          "/verify-email#token=t0k3n",
          "/reset-password#token=t0k3n",
          "/forgot-password",
          "/connectors/complete#token=t0k3n",
          "/auth/callback?code=c0de&state=st4te",
          "/dashboards/00000000-0000-0000-0000-000000000000/panels?token=t0k3n",
        ];
        for (const url of pages) {
          await page.goto(url);
          await settle(page);
          rec.expectNone(`${url} (${scheme})`);
        }
      },
    );
  }

  // HEL-2161 (merged after the walk was written): the Google button's logo (a PNG) and font (a woff2) are served from Helio.
  // Under Report-Only the policy blocks nothing, so the "served 200 / font loaded / logo decodes" assertions prove the assets
  // exist and load, not that the policy allows them; only `rec.expectNone` (a recorded violation) can fail because of the policy.
  for (const scheme of ["light", "dark"] as const) {
    test(
      `the Google button's logo and font load under the policy on /login and /register (${scheme})`,
      { tag: "@prod-build" },
      async ({ page }) => {
        test.setTimeout(60_000);
        await page.emulateMedia({ colorScheme: scheme });
        await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), scheme);
        const rec = await recordViolations(page);
        const served: { url: string; status: number }[] = [];
        page.on("response", (r) => {
          if (/google-g-(light|dark)|google-sans-medium-ascii/.test(r.url()))
            served.push({ url: r.url(), status: r.status() });
        });
        for (const url of ["/login", "/register"]) {
          served.length = 0;
          await page.goto(url);
          await settle(page);
          await page.evaluate(() => document.fonts.ready.then(() => undefined));
          expect(served.some((s) => /google-g-/.test(s.url) && s.status === 200)).toBe(true);
          expect(served.some((s) => /google-sans/.test(s.url) && s.status === 200)).toBe(true);
          const loaded = await page.evaluate(() =>
            [...document.fonts].some((f) => /Google Sans/.test(f.family) && f.status === "loaded"),
          );
          expect(loaded, `Google Sans loaded on ${url}`).toBe(true);
          const logoWidth = await page.evaluate(async () => {
            const logo = document.querySelector(".google-signin-btn__logo") as HTMLElement;
            const m = /url\("?([^")]+)"?\)/.exec(getComputedStyle(logo).backgroundImage)?.[1] ?? "";
            const img = new Image();
            img.src = m;
            await img.decode();
            return img.naturalWidth;
          });
          expect(logoWidth).toBe(160);
          rec.expectNone(`${url} (${scheme})`);
        }
      },
    );
  }

  test(
    "a report reaches the API origin from a normal page and from a no-referrer page",
    { tag: "@prod-build" },
    async ({ page }) => {
      test.setTimeout(60_000);
      const posted: string[] = [];
      const reports: {
        origin: string | undefined;
        contentType: string | undefined;
        status: number;
      }[] = [];
      page.on("response", (res) => {
        const req = res.request();
        if (req.method() === "POST" && new URL(req.url()).pathname === "/api/csp-reports") {
          expect(new URL(req.url()).port, "cross-origin: the backend port, not the page's").toBe(
            BACKEND_PORT,
          );
          // `allHeaders` carries the headers the network stack added (Origin); `headers()` does not.
          posted.push(req.postData() ?? "");
          void req.allHeaders().then((h) =>
            reports.push({
              origin: h["origin"],
              contentType: h["content-type"],
              status: res.status(),
            }),
          );
        }
      });
      const inject = () =>
        page.evaluate(() => {
          const s = document.createElement("script");
          s.textContent = "window.__injected = 1;";
          document.head.append(s);
        });

      await page.goto("/login");
      await settle(page);
      await inject();
      await expect.poll(() => reports.length, { message: "a report from the normal page" }).toBe(1);
      expect(reports[0].origin).toBe(new URL(page.url()).origin);
      expect(reports[0].contentType).toContain("application/csp-report");
      expect(reports[0].status).toBe(204);
      // The seam: the real browser's body has exactly the keys of the sample the backend spec sanitizes.
      const sample = JSON.parse(
        fs.readFileSync(
          path.resolve(
            __dirname,
            "../shared-test-fixtures/csp-reports/chromium-inline-script-report.json",
          ),
          "utf8",
        ),
      ) as { "csp-report": Record<string, unknown> };
      const real = (JSON.parse(posted[0]) as typeof sample)["csp-report"];
      expect(Object.keys(real).sort()).toEqual(Object.keys(sample["csp-report"]).sort());
      expect(real["effective-directive"]).toBe(sample["csp-report"]["effective-directive"]);
      expect(real["blocked-uri"]).toBe(sample["csp-report"]["blocked-uri"]);

      await page.goto("/verify-email#token=t0k3n");
      await settle(page);
      await inject();
      await expect
        .poll(() => reports.length, { message: "a report from the no-referrer page" })
        .toBe(2);
      // Measured (HEL-1859 design D8): Chromium sends the page's own origin even from a no-referrer page (Fetch would allow
      // `null`); Firefox and Safari may send `null`, which `cors(...)` would reject, hence the mount outside it.
      expect([new URL(page.url()).origin, "null"]).toContain(reports[1].origin);
      expect(reports[1].status).toBe(204);
    },
  );

  test(
    "the real backend answers 204 to a report with Origin null, a foreign Origin and none",
    { tag: "@prod-build" },
    async ({ playwright }) => {
      const api = await playwright.request.newContext({
        baseURL: `http://localhost:${BACKEND_PORT}`,
      });
      const body = JSON.stringify({
        "csp-report": {
          "effective-directive": "img-src",
          "blocked-uri": "https://x.example.test/a.png",
          disposition: "report",
        },
      });
      for (const origin of ["null", "https://evil.example", undefined]) {
        const res = await api.post("/api/csp-reports", {
          data: body,
          headers: {
            "content-type": "application/csp-report",
            ...(origin === undefined ? {} : { origin }),
          },
        });
        expect(res.status(), `Origin ${origin}`).toBe(204);
      }
      const wrongType = await api.post("/api/csp-reports", {
        data: body,
        headers: { "content-type": "application/json" },
      });
      expect(wrongType.status()).toBe(204);
      await api.dispose();
    },
  );
});
