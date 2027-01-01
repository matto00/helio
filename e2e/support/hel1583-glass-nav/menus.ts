import { expect, test } from "@playwright/test";
import { currentUserId } from "../auth";
import { evidencePath } from "../evidencePath";
import { setUserTierForTest } from "../historySeed";
import { CSRF, NAV, navGeometry, openAt } from "./basics";

export function glassNavMenuTests(theme: "light" | "dark") {
  test("a free-tier user reaches the assistant overlay in one tap; the header has no avatar", async ({
    page,
    request,
  }) => {
    // HEL-2032: the dashboard view has no assistant button; it is on Home.
    await openAt(page, request, 375, theme, `free${theme}`, "/home");
    await expect(page.getByRole("button", { name: "User menu" })).toHaveCount(0);
    await page.getByRole("button", { name: "Open assistant" }).click();
    const dialog = page.getByRole("dialog", { name: "Assistant conversation" });
    await expect(dialog).toBeVisible();
    await expect(dialog.getByRole("button", { name: "Request access in Settings" })).toBeVisible();
    await expect(dialog.getByRole("link", { name: /Browse all conversations/ })).toHaveCount(0);
  });

  test("a beta user reaches /chat in two taps: Open assistant, then Browse all conversations", async ({
    page,
    request,
  }) => {
    await openAt(page, request, 375, theme, `beta${theme}`, "/home");
    setUserTierForTest(await currentUserId(page.request), "beta");
    await page.reload();
    await expect(page.locator(".bottom-nav")).toBeVisible();
    await page.getByRole("button", { name: "Open assistant" }).click();
    await page.getByRole("link", { name: /Browse all conversations/ }).click();
    await expect(page).toHaveURL(/\/chat$/);
    // React Router pushes the URL before React commits the transition, so the URL can match while the previous
    // page (and its current tab) is still the rendered tree. Wait for ChatPage's own composer in <main> (absent
    // from /dashboards, and the overlay's copy is in the dialog, not <main>) so the snapshot is of the /chat tree.
    await expect(page.getByRole("main").getByRole("textbox", { name: "Message" })).toBeVisible();
    // /chat belongs to no tab.
    const g = await navGeometry(page);
    expect(g.tabs.filter((t) => t.current !== null)).toEqual([]);
  });

  test("an owner reaches Usage through the Me menu, which opens above the nav", async ({
    page,
    request,
  }) => {
    await openAt(page, request, 375, theme, `owner${theme}`);
    setUserTierForTest(await currentUserId(page.request), "owner");
    await page.reload();
    await expect(page.locator(".bottom-nav")).toBeVisible();
    await page.locator(NAV).getByRole("button", { name: "Me", exact: true }).click();
    const menu = page.getByRole("menu");
    await expect(menu).toBeVisible();
    await expect(menu.getByRole("menuitem")).toHaveText([
      "Alerts",
      "Settings",
      "Usage",
      "Getting started",
      "Sign out",
    ]);
    const geometry = await page.evaluate(() => {
      const menuEl = document.querySelector<HTMLElement>("[role='menu']")!.getBoundingClientRect();
      const navEl = document.querySelector<HTMLElement>(".bottom-nav")!.getBoundingClientRect();
      const cx = menuEl.left + menuEl.width / 2;
      const cy = menuEl.top + menuEl.height / 2;
      return {
        menuBottom: menuEl.bottom,
        navTop: navEl.top,
        menuRight: menuEl.right,
        viewWidth: document.documentElement.clientWidth,
        topIsMenu: document.elementFromPoint(cx, cy)?.closest("[role='menu']") !== null,
      };
    });
    expect(geometry.menuBottom).toBeLessThanOrEqual(geometry.navTop);
    expect(geometry.menuRight).toBeLessThanOrEqual(geometry.viewWidth);
    expect(geometry.topIsMenu).toBe(true);
    await menu.getByRole("menuitem", { name: "Usage" }).click();
    await expect(page).toHaveURL(/\/admin\/usage$/);
    await expect(
      page.locator(NAV).getByRole("button", { name: "Me", exact: true }),
    ).toHaveAttribute("aria-current", "true");
  });

  test("the refreshed line sits above the chip row on a dashboard whose pipeline has run", async ({
    page,
    request,
  }) => {
    await openAt(page, request, 375, theme, `refresh${theme}`);
    const api = page.request;
    const post = async <T>(url: string, data: unknown): Promise<T> => {
      const res = await api.post(url, { data, headers: CSRF });
      expect(res.status(), `${url}: ${await res.text()}`).toBeLessThan(300);
      return (await res.json()) as T;
    };
    const dash = await post<{ id: string }>("/api/dashboards", { name: "HEL-1583 Refresh" });
    const source = await post<{ id: string }>("/api/data-sources", {
      name: "HEL-1583 refresh source",
      type: "static",
      columns: [
        { name: "region", type: "string" },
        { name: "revenue", type: "integer" },
      ],
      rows: [["East", 100]],
    });
    const pipeline = await post<{ id: string }>("/api/pipelines", {
      name: "HEL-1583 refresh pipeline",
      roots: [{ sourceId: source.id }],
    });
    const output = await post<{ id: string }>(`/api/pipelines/${pipeline.id}/outputs`, {
      kind: "table",
      name: "HEL-1583 refresh output",
      config: {},
    });
    await post(`/api/pipelines/${pipeline.id}/run`, {});
    await post("/api/panels", {
      dashboardId: dash.id,
      title: "Refresh table",
      type: "output",
      config: { outputId: output.id },
    });
    await post("/api/panels", {
      dashboardId: dash.id,
      title: "Refresh note",
      type: "markdown",
      config: { content: "note" },
    });
    await page.goto(`/dashboards/${dash.id}`);
    const line = page.locator(".dashboard-refresh-line");
    await expect(line).toBeVisible();
    await expect(line).toHaveText(/^refreshed /);
    const geometry = await page.evaluate(() => {
      const lineEl = document.querySelector<HTMLElement>(".dashboard-refresh-line")!;
      const row = document.querySelector<HTMLElement>(".dashboard-chip-row")!;
      const header = document.querySelector<HTMLElement>(".app-command-bar")!;
      return {
        first: lineEl.parentElement!.firstElementChild === lineEl,
        lineBottom: lineEl.getBoundingClientRect().bottom,
        rowTop: row.getBoundingClientRect().top,
        lineLeft: lineEl.getBoundingClientRect().left,
        headerHeight: header.getBoundingClientRect().height,
        // The token resolves to calc(40px + 1rem); measure what it paints through a probe, not its source text.
        tokenHeight: (() => {
          const probe = document.createElement("div");
          probe.style.cssText =
            "position:absolute;visibility:hidden;height:var(--app-command-bar-height)";
          document.body.appendChild(probe);
          const h = probe.getBoundingClientRect().height;
          probe.remove();
          return h;
        })(),
      };
    });
    expect(geometry.first).toBe(true);
    expect(geometry.lineBottom).toBeLessThanOrEqual(geometry.rowTop);
    expect(geometry.lineLeft).toBe(12);
    expect(geometry.headerHeight).toBe(geometry.tokenHeight);
    expect(geometry.headerHeight, "the 56px phone command bar is unchanged").toBe(56);
    // The desktop meta row's facts are `--font-mono` (HANDOFF: "slim mono meta row"); the phone caption resolves the same stack.
    const fonts = await page.evaluate(() => {
      const probe = document.createElement("span");
      probe.style.fontFamily = "var(--font-mono)";
      document.body.appendChild(probe);
      const mono = getComputedStyle(probe).fontFamily;
      probe.remove();
      const line = getComputedStyle(document.querySelector(".dashboard-refresh-line")!).fontFamily;
      return { line, mono };
    });
    expect(fonts.line, "refreshed line uses the --font-mono stack").toBe(fonts.mono);
    await page.screenshot({ path: evidencePath("HEL-1583", `refreshed-line-375-${theme}.png`) });
  });
}
