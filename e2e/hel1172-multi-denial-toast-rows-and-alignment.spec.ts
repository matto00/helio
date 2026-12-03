import { expect, test, type Page } from "@playwright/test";
import { registerAndLogin, registerUser } from "./support/auth";
import { AUTH } from "./support/hel1172-multi-denial-toast";
import {
  applyTheme,
  iconToTextOffset,
  seedMultiDenial,
  submitNote,
  type SeededPipeline,
} from "./support/multiDenialSeed";
import { bisectHitExtent } from "./support/touchTargetProbe";

// HEL-1172 — live-browser proof of the multi-denial toast: ONE dataset write denying TWO pipelines
// shows one persistent toast whose rows link to each pipeline's page and carry their own
// "Run to update". The seed (e2e/support/multiDenialSeed.ts) uses hel1096's denial mechanism. HEL-1840: rows are
// ordered by pipeline NAME; the seed assigns names after creation so the id order is always the reverse of the name
// order, and no expected order below is ever derived from an id sort.
test.describe("HEL-1172 multi-denial toast (real backend)", () => {
  test.setTimeout(180_000);

  /** Describes the focused element: its tag, accessible-ish label and href. */
  function activeElementInfo(page: Page) {
    return page.evaluate(() => {
      const el = document.activeElement;
      return {
        tag: el?.tagName ?? null,
        label: el?.getAttribute("aria-label") ?? el?.textContent?.trim() ?? null,
        href: el?.getAttribute("href") ?? null,
        isBody: el === document.body,
      };
    });
  }

  test("one toast lists every pipeline in name order, persists, exposes computed ARIA, and each row runs only its pipeline; focus never drops to body", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "rows" });
    const [alpha, beta, gamma] = await seedMultiDenial(
      request,
      ["HEL-1172 Alpha", "HEL-1172 Beta", "HEL-1172 Gamma"],
      { idsOppositeToNames: true },
    );
    // The seed discriminates: the ids run opposite to the names, so only a name sort yields Alpha, Beta, Gamma.
    expect([alpha.id, beta.id, gamma.id]).toEqual(
      [alpha.id, beta.id, gamma.id].sort((x, y) => y.localeCompare(x)),
    );

    const runPosts: string[] = [];
    page.on("request", (req) => {
      const m = /\/api\/pipelines\/([^/]+)\/run$/.exec(new URL(req.url()).pathname);
      if (req.method() === "POST" && m) runPosts.push(m[1]);
    });

    await page.goto("/dashboards");
    const form = await submitNote(page, "denies three");

    const toast = page.locator(".toast--warning").filter({ has: page.locator(".toast__list") });
    await expect(toast).toHaveCount(1);
    for (const p of [alpha, beta, gamma]) {
      await expect(toast.getByRole("link", { name: p.name })).toHaveAttribute(
        "href",
        `/pipelines/${p.id}`,
      );
    }
    const run = (p: SeededPipeline) =>
      toast.getByRole("button", { name: `Run to update: ${p.name}` });
    await expect(run(alpha)).toBeVisible();
    await expect(run(beta)).toBeVisible();
    await expect(run(gamma)).toBeVisible();
    await expect(run(alpha)).toHaveAccessibleDescription(/too many steps/i);

    // Persistent: still there well past the 4 s default auto-dismiss.
    await page.waitForTimeout(5500);
    await expect(toast).toHaveCount(1);

    // Rows are ordered by pipeline name (HEL-1840 / HEL-1844), not id. Keyboard order follows the rendered order:
    // each row's link -> its run -> the next row's link -> ...
    const rows = [alpha, beta, gamma];
    await expect(toast.locator(".toast__link")).toHaveText(rows.map((r) => r.name));
    await toast.getByRole("link", { name: rows[0].name }).focus();
    for (const [i, row] of rows.entries()) {
      if (i > 0) {
        await page.keyboard.press("Tab");
        await expect(toast.getByRole("link", { name: row.name })).toBeFocused();
      }
      await page.keyboard.press("Tab");
      await expect(run(row)).toBeFocused();
    }

    // Enter on Beta's run: only Beta runs, its action goes, focus lands on Beta's own link.
    await form.getByRole("button", { name: "Submit" }).focus();
    await run(beta).focus();
    await page.keyboard.press("Enter");
    await expect.poll(() => runPosts).toEqual([beta.id]);
    await expect(run(beta)).toHaveCount(0);
    await expect(run(alpha)).toBeVisible();
    await expect(toast.getByRole("link", { name: beta.name })).toBeFocused();

    await run(alpha).focus();
    await page.keyboard.press("Enter");
    await expect.poll(() => runPosts).toEqual([beta.id, alpha.id]);
    await expect(toast).toHaveCount(1);

    // Enter on Gamma's run (the last action): the toast closes and focus returns to the control focus came
    // from -- the form's Submit button here, since focus entered the toast straight from it.
    await form.getByRole("button", { name: "Submit" }).focus();
    await run(gamma).focus();
    await page.keyboard.press("Enter");
    await expect.poll(() => runPosts).toEqual([beta.id, alpha.id, gamma.id]);
    await expect(toast).toHaveCount(0);
    const active = await activeElementInfo(page);
    expect(active.isBody).toBe(false);
    expect(active).toMatchObject({ tag: "BUTTON", label: "Submit" });
  });

  test("a row's pipeline link opens that pipeline's page", async ({ page, request }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "link" });
    const [, beta] = await seedMultiDenial(request, ["HEL-1172 Alpha", "HEL-1172 Beta"], {
      idsOppositeToNames: true,
    });
    await page.goto("/dashboards");
    await submitNote(page, "link test");

    await page.getByRole("link", { name: "HEL-1172 Beta" }).click();
    await expect(page).toHaveURL(new RegExp(`/pipelines/${beta.id}`));
  });

  test("rapid identical writes leave one toast", async ({ page, request }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "storm" });
    await seedMultiDenial(request, ["HEL-1172 Alpha", "HEL-1172 Beta"]);
    await page.goto("/dashboards");
    await submitNote(page, "one");
    await submitNote(page, "two");
    await submitNote(page, "three");

    await expect(
      page.locator(".toast--warning").filter({ has: page.locator(".toast__list") }),
    ).toHaveCount(1);
  });

  // DESIGN.md §3: every touch control clears 44px. bisectHitExtent walks outward from each control's centre with
  // elementFromPoint and asserts >= 44 - samplingStep itself, so a row whose expander is truncated by a neighbour
  // (tiling) or clipped by the scroll list fails here.
  test("390px: every in-toast link and run action has a 44px hit region on the y axis", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "touch" });
    await seedMultiDenial(request, ["HEL-1172 Alpha", "HEL-1172 Beta"]);
    await page.setViewportSize({ width: 390, height: 844 });
    await page.goto("/dashboards");
    await submitNote(page, "touch");

    const toast = page.locator(".toast--warning").filter({ has: page.locator(".toast__list") });
    await expect(toast).toHaveCount(1);
    for (const name of ["HEL-1172 Alpha", "HEL-1172 Beta"]) {
      await toast.getByRole("link", { name }).scrollIntoViewIfNeeded();
      await bisectHitExtent(page, toast.getByRole("link", { name }), "y");
      await toast.getByRole("button", { name: `Run to update: ${name}` }).scrollIntoViewIfNeeded();
      await bisectHitExtent(
        page,
        toast.getByRole("button", { name: `Run to update: ${name}` }),
        "y",
      );
    }
  });

  test("390px: the single-pipeline toast's 'Run to update' has a 44px hit region", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "touch-single" });
    await seedMultiDenial(request, ["HEL-1172 Solo"]);
    await page.setViewportSize({ width: 390, height: 844 });
    await page.goto("/dashboards");
    await submitNote(page, "touch single");

    const runBtn = page.locator(".toast--warning").getByRole("button", { name: "Run to update" });
    await expect(runBtn).toBeVisible();
    await bisectHitExtent(page, runBtn, "y");
  });

  // HEL-1840 D2. The first row's link lines up with the variant icon the way a single-message toast's text does.
  const ALIGNMENT_CASES = [
    { theme: "light", viewport: { width: 390, height: 844 } },
    { theme: "dark", viewport: { width: 390, height: 844 } },
    { theme: "light", viewport: { width: 1280, height: 800 } },
  ] as const;
  for (const { theme, viewport } of ALIGNMENT_CASES) {
    test(`${viewport.width}px ${theme}: the first row lines up with the icon as a single-message toast's text does`, async ({
      page,
      request,
      browser,
      baseURL,
    }) => {
      // Reference: the single-message toast's icon -> text offset at this viewport and theme (its own user).
      let singleOffset = 0;
      const refContext = await browser.newContext({ baseURL, viewport, ignoreHTTPSErrors: true });
      try {
        const refPage = await refContext.newPage();
        // The registration cookie already authenticates this context (no UI login needed).
        await registerUser(refContext.request, { ...AUTH, label: "align-ref" });
        await seedMultiDenial(refContext.request, ["HEL-1172 Solo"]);
        await applyTheme(refPage, theme);
        await submitNote(refPage, "single");
        const single = refPage.locator(".toast--warning").filter({
          has: refPage.locator(".toast__message:visible"),
        });
        await expect(single).toHaveCount(1);
        singleOffset = await iconToTextOffset(single, ".toast__message");
      } finally {
        await refContext.close();
      }

      await registerAndLogin(page, request, { ...AUTH, label: "align" });
      await seedMultiDenial(request, ["HEL-1172 Alpha", "HEL-1172 Beta"], {
        idsOppositeToNames: true,
      });
      await page.setViewportSize(viewport);
      await applyTheme(page, theme);
      await submitNote(page, "align");
      const toast = page.locator(".toast--warning").filter({ has: page.locator(".toast__list") });
      await expect(toast).toHaveCount(1);
      const multiOffset = await iconToTextOffset(toast, ".toast__list .toast__link");
      console.log(
        `[HEL-1840] ${viewport.width}px ${theme} single=${singleOffset} multi=${multiOffset}`,
      );
      expect(Math.abs(multiOffset - singleOffset)).toBeLessThanOrEqual(1);

      // Precedence 1 (phone width, where the touch expanders exist): they keep their 44px y extent.
      if (viewport.width <= 768) {
        await bisectHitExtent(page, toast.getByRole("link", { name: "HEL-1172 Alpha" }), "y");
        await bisectHitExtent(
          page,
          toast.getByRole("button", { name: "Run to update: HEL-1172 Beta" }),
          "y",
        );
      }
    });
  }
});
