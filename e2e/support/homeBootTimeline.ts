import type { Page, Response } from "@playwright/test";

// HEL-1850 -- a diagnostic recorder for the Home first-render budget. When a Home assertion made right after
// `page.goto(..., { waitUntil: "commit" })` sees nothing, the timeline says WHICH stage was late: the app boot (no
// `/api/auth/me` yet), the dashboards request (issued late or answered late, with the body length), or the render
// (Home region / skeleton / shelf cards). Nothing here changes what a test asserts.

export interface HomeBootTimeline {
  /** Marks the moment `goto` resolved (navigation committed). */
  markCommit: () => void;
  /** A one-line-per-event report, times in ms since commit. */
  report: () => Promise<string>;
}

interface Mark {
  at: number;
  what: string;
}

export async function installHomeBootTimeline(page: Page): Promise<HomeBootTimeline> {
  const marks: Mark[] = [];
  let commitAt = 0;
  const mark = (what: string) => marks.push({ at: Date.now(), what });

  await page.addInitScript(() => {
    const w = window as unknown as { __h1850: { at: number; what: string }[] };
    w.__h1850 = [];
    const note = (what: string) => w.__h1850.push({ at: Date.now(), what });
    note("document-start");
    const seen = new Set<string>();
    const probe = () => {
      const checks: [string, string][] = [
        ["home-region", 'section[aria-label="Home"]'],
        ["shelf-skeleton", '.home-shelf[aria-label="Loading dashboards"]'],
        ["shelf-item", ".home-shelf__item"],
      ];
      for (const [name, selector] of checks) {
        if (!seen.has(name) && document.querySelector(selector) !== null) {
          seen.add(name);
          note(name);
        }
      }
    };
    new MutationObserver(probe).observe(document, { childList: true, subtree: true });
    document.addEventListener("DOMContentLoaded", () => note("DOMContentLoaded"));
  });

  page.on("request", (req) => {
    const url = req.url();
    if (/\/api\/(auth\/me|dashboards|home-summary)(\?|$)/.test(url) && req.method() === "GET") {
      mark(`request ${new URL(url).pathname}`);
    }
  });
  page.on("response", async (res: Response) => {
    const url = res.url();
    if (
      /\/api\/(auth\/me|dashboards|home-summary)(\?|$)/.test(url) &&
      res.request().method() === "GET"
    ) {
      const body = await res.body().catch(() => Buffer.alloc(0));
      mark(`response ${new URL(url).pathname} status=${res.status()} bytes=${body.length}`);
    }
  });

  return {
    markCommit: () => {
      commitAt = Date.now();
    },
    report: async () => {
      const inPage = await page
        .evaluate(() => (window as unknown as { __h1850?: Mark[] }).__h1850 ?? [])
        .catch(() => [] as Mark[]);
      const all = [...marks, ...inPage.map((m) => ({ at: m.at, what: `page ${m.what}` }))].sort(
        (a, b) => a.at - b.at,
      );
      return all.map((m) => `${String(m.at - commitAt).padStart(6)} ms  ${m.what}`).join("\n");
    },
  };
}
