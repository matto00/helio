import { expect, test } from "@playwright/test";
import { CSRF, AUTH, card, makeDashboard, makePanel } from "./support/hel2028Groups";
import { registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";

// HEL-2028 skeptic-final-1: a stored `auto` group places members by role whatever the config order: a headline member
// above the hero, the detail below the body, and the supporting members sharing one row. Seeds its own user and
// dashboard through the API and deletes them by exact id.

test("a stored auto group draws headline above the hero, supporting in one row, detail last (config order scrambled)", async ({
  page,
  request,
}) => {
  test.setTimeout(150_000);
  await page.setViewportSize({ width: 1600, height: 1400 });
  await registerAndLogin(page, request, AUTH);
  const dashboardId = await makeDashboard(request, "HEL-2028 roles");
  const detail = await makePanel(request, dashboardId, "Detail C", "markdown");
  const supA = await makePanel(request, dashboardId, "Sup A", "markdown");
  const supB = await makePanel(request, dashboardId, "Sup B", "markdown");
  const head = await makePanel(request, dashboardId, "Head D", "markdown");
  const hero = await makePanel(request, dashboardId, "Hero E", "image");
  const body = await makePanel(request, dashboardId, "Body F", "markdown");
  const res = await request.post("/api/panels", {
    data: {
      dashboardId,
      title: "Roles group",
      type: "group",
      config: {
        members: [
          { panelId: detail, role: "detail" },
          { panelId: supA, role: "supporting" },
          { panelId: supB, role: "supporting" },
          { panelId: head, role: "headline" },
          { panelId: hero, role: "hero" },
          { panelId: body, role: "body" },
        ],
        arrangement: "auto",
      },
    },
    headers: CSRF,
  });
  expect(res.status(), await res.text()).toBe(201);
  const groupId = ((await res.json()) as { id: string }).id;
  try {
    // Widen the group so the hero sits beside the body (8+ lg-equivalent columns).
    const list = await request.get("/api/dashboards?limit=500");
    const current = (
      (await list.json()) as {
        items: {
          id: string;
          layoutVersion: number;
          layout: Record<string, { panelId: string; x: number; y: number; w: number; h: number }[]>;
        }[];
      }
    ).items.find((d) => d.id === dashboardId)!;
    const cols: Record<string, number> = { lg: 12, md: 10, sm: 6, xs: 2 };
    const layout = Object.fromEntries(
      Object.entries(current.layout).map(([bp, items]) => [
        bp,
        items.map((i) => (i.panelId === groupId ? { ...i, x: 0, w: cols[bp] } : i)),
      ]),
    );
    const patched = await request.patch(`/api/dashboards/${dashboardId}/update`, {
      data: {
        fields: ["layout"],
        dashboard: { layout, expectedLayoutVersion: current.layoutVersion },
      },
      headers: CSRF,
    });
    expect(patched.status(), await patched.text()).toBe(200);

    for (const theme of ["light", "dark"] as const) {
      await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
      await page.goto(`/dashboards/${dashboardId}`);
      await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
      await expect(card(page)).toHaveCount(1, { timeout: 20_000 });
      await page.waitForTimeout(1500); // the card settles on its measured height
      const box = async (selector: string) => {
        const b = await page.locator(selector).first().boundingBox();
        expect(b, selector).not.toBeNull();
        return b as { x: number; y: number; width: number; height: number };
      };
      const headBox = await box(`[data-story-member="${head}"]`);
      const heroBox = await box(`[data-story-media="${hero}"]`);
      const bodyBox = await box(`[data-story-member="${body}"]`);
      const supABox = await box(`[data-story-member="${supA}"]`);
      const supBBox = await box(`[data-story-member="${supB}"]`);
      const detailBox = await box(`[data-story-member="${detail}"]`);
      expect(headBox.y + headBox.height).toBeLessThanOrEqual(heroBox.y + 1); // headline above the hero
      expect(bodyBox.x).toBeGreaterThan(heroBox.x + heroBox.width - 2); // body beside the hero at 12 columns
      const mainBottom = Math.max(heroBox.y + heroBox.height, bodyBox.y + bodyBox.height);
      expect(Math.min(supABox.y, supBBox.y)).toBeGreaterThanOrEqual(mainBottom - 1); // supporting below the main band
      expect(Math.abs(supABox.y - supBBox.y)).toBeLessThanOrEqual(1); // one row
      expect(supBBox.x).toBeGreaterThan(supABox.x); // side by side
      expect(detailBox.y).toBeGreaterThanOrEqual(supABox.y + supABox.height - 1); // detail last
      // No 320 px empty slot for a one-line supporting text member.
      expect(supABox.height).toBeLessThan(200);
      await page.screenshot({ path: evidencePath("HEL-2028", `roles-auto-${theme}.png`) });
    }
  } finally {
    await request.delete(`/api/panels/${groupId}`, { headers: CSRF });
    await request.delete(`/api/dashboards/${dashboardId}`, { headers: CSRF });
  }
});
