import { writeFileSync } from "node:fs";
import { expect, test, type Page } from "@playwright/test";
import { registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { deleteExact } from "./support/remountBurstSeed";
import { MIN_CANVAS_PX, seed } from "./support/hel1398-chart-narrow-footnotes";

// HEL-1398 -- a w=2, h=4 chart (the grid's narrowest/shortest card) carrying BOTH the annotation
// footnote and the truncation note must keep a usable chart canvas. Red-first: on the unfixed code the
// two footnotes eat the card and the canvas collapses. Measured in the running app, light + dark,
// plus the phone stack (reported only -- HEL-1438 owns the stack card height) and the live
// "matching rows" wording under a viewer filter (item 4).

const DESKTOP = { width: 1900, height: 1000 };
const PHONE = { width: 390, height: 844 };

interface Measure {
  card: number;
  cardWidth: number;
  header: number;
  annotation: { h: number; lines: number; text: string } | null;
  note: { h: number; lines: number; text: string; visibleText: string } | null;
  canvas: number;
  canvasWidth: number;
  chain: string[];
}

async function measure(page: Page, title: string, surface: string): Promise<Measure> {
  return page
    .locator(surface, { hasText: title })
    .first()
    .evaluate((card) => {
      const r = (el: Element | null) => (el ? el.getBoundingClientRect() : null);
      const lines = (el: Element | null) => {
        if (!el) return 0;
        const lh = parseFloat(getComputedStyle(el).lineHeight);
        const cs = getComputedStyle(el);
        const pad = parseFloat(cs.paddingTop) + parseFloat(cs.paddingBottom);
        return Math.round((el.getBoundingClientRect().height - pad) / lh);
      };
      const visibleText = (el: Element) => {
        let out = "";
        el.querySelectorAll(":scope > span").forEach((s) => {
          if (getComputedStyle(s).display !== "none" && s.getBoundingClientRect().width > 2) {
            out += (s as HTMLElement).innerText;
          }
        });
        return out || (el as HTMLElement).innerText;
      };
      const chain: string[] = [];
      let el: Element | null = card.querySelector(".chart-panel__canvas");
      while (el && el !== card.parentElement) {
        const cs = getComputedStyle(el);
        chain.unshift(
          `${el.tagName.toLowerCase()}.${(el.getAttribute("class") ?? "").split(" ").slice(0, 2).join(".")} h=${el.getBoundingClientRect().height.toFixed(1)} pad=${cs.paddingTop}/${cs.paddingBottom}`,
        );
        for (const sib of Array.from(el.parentElement?.children ?? [])) {
          if (sib !== el && !sib.classList.contains("chart-panel__annotation"))
            chain.unshift(
              `  sibling ${sib.tagName.toLowerCase()}.${(sib.getAttribute("class") ?? "").split(" ")[0]} h=${sib.getBoundingClientRect().height.toFixed(1)}`,
            );
        }
        el = el.parentElement;
      }
      const ann = card.querySelector(".chart-panel__annotation");
      const note = card.querySelector(".chart-panel__truncation-note");
      const header = card.querySelector(".panel-card__header, header");
      return {
        card: r(card)!.height,
        cardWidth: r(card)!.width,
        header: r(header)?.height ?? 0,
        annotation: ann
          ? { h: r(ann)!.height, lines: lines(ann), text: (ann as HTMLElement).innerText }
          : null,
        note: note
          ? {
              h: r(note)!.height,
              lines: lines(note),
              text: (note as HTMLElement).innerText,
              visibleText: visibleText(note),
            }
          : null,
        canvas: r(card.querySelector(".chart-panel__canvas"))!.height,
        canvasWidth: r(card.querySelector(".chart-panel__canvas"))!.width,
        chain,
      };
    });
}

for (const theme of ["light", "dark"] as const) {
  test.describe(`HEL-1398 (${theme})`, () => {
    test.setTimeout(180_000);

    test(`w=2,h=4 chart with annotation + truncation note keeps >= ${MIN_CANVAS_PX}px canvas`, async ({
      page,
      request,
    }) => {
      await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
      const { email } = await registerAndLogin(page, request, {
        prefix: "hel1398",
        label: theme,
        displayName: "HEL-1398",
        isolate: true,
      });
      const ids = await seed(request, 2, 4);
      console.log(`[HEL-1398 e2e] user ${email} created ${JSON.stringify(ids)}`);
      try {
        await page.setViewportSize(DESKTOP);
        await page.goto(`/dashboards/${ids.dashboard}`);
        const card = page.locator(".react-grid-item", { hasText: "HEL-1398 narrow" });
        await expect(card.locator(".chart-panel__truncation-note")).toBeVisible({
          timeout: 20_000,
        });
        await page.waitForTimeout(1_000);
        const m = await measure(page, "HEL-1398 narrow", ".react-grid-item");
        console.log(`[HEL-1398 measure desktop ${theme}] ${JSON.stringify(m)}`);
        writeFileSync(
          evidencePath("HEL-1398", `measure-desktop-${theme}.json`),
          JSON.stringify(m, null, 2),
        );
        await page.mouse.move(0, 0);
        await card.screenshot({ path: evidencePath("HEL-1398", `w2-card-${theme}.png`) });

        // Phone stack: report-only (HEL-1438 owns the stack card height).
        await page.setViewportSize(PHONE);
        await expect(page.locator(".mobile-panel-stack:not([aria-hidden='true'] *)")).toBeVisible();
        const stackCard = page.locator(".mobile-panel-stack__item", { hasText: "HEL-1398 narrow" });
        await expect(stackCard.locator(".chart-panel__truncation-note")).toBeVisible({
          timeout: 20_000,
        });
        await page.waitForTimeout(1_000);
        const s = await measure(page, "HEL-1398 narrow", ".mobile-panel-stack__item");
        console.log(`[HEL-1398 measure phone-stack ${theme}] ${JSON.stringify(s)}`);
        writeFileSync(
          evidencePath("HEL-1398", `measure-phone-${theme}.json`),
          JSON.stringify(s, null, 2),
        );
        await stackCard.screenshot({ path: evidencePath("HEL-1398", `phone-card-${theme}.png`) });

        // C2: the narrowest phone viewport still gets the stack's unchanged long form.
        await page.setViewportSize({ width: 320, height: 700 });
        await page.waitForTimeout(800);
        const s320 = await measure(page, "HEL-1398 narrow", ".mobile-panel-stack__item");
        console.log(`[HEL-1398 measure phone-stack-320 ${theme}] ${JSON.stringify(s320)}`);
        writeFileSync(
          evidencePath("HEL-1398", `measure-phone320-${theme}.json`),
          JSON.stringify(s320, null, 2),
        );

        // The assertions (desktop w=2).
        for (const stack of [s, s320]) {
          expect(stack.note!.visibleText, "phone stack keeps the full sentence").toBe(
            "Based on the first 200 of 500 rows.",
          );
          expect(stack.canvas, "phone stack canvas unchanged by the narrow query").toBe(100);
        }
        expect(m.note!.visibleText, "narrow card shows the short form").toBe("200 of 500 rows.");
        for (const f of [m.annotation!, m.note!]) {
          expect(f.lines, "footnotes clamp to one line").toBe(1);
        }
        expect(m.cardWidth, "card is the narrow w=2 card").toBeLessThan(300);
        expect(m.annotation, "annotation rendered").not.toBeNull();
        expect(m.note, "truncation note rendered").not.toBeNull();
        expect(m.canvas, `canvas height (measured ${m.canvas}px)`).toBeGreaterThanOrEqual(
          MIN_CANVAS_PX,
        );
      } finally {
        await deleteExact(request, `/api/dashboards/${ids.dashboard}`);
        await deleteExact(request, `/api/pipelines/${ids.pipeline}`);
        await deleteExact(request, `/api/data-sources/${ids.source}`);
      }
    });

    test(`item 4: "matching rows" wording live under a viewer filter`, async ({
      page,
      request,
    }) => {
      await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
      const { email } = await registerAndLogin(page, request, {
        prefix: "hel1398m",
        label: theme,
        displayName: "HEL-1398 matching",
        isolate: true,
      });
      const ids = await seed(request, 6, 6, true);
      console.log(`[HEL-1398 e2e] user ${email} created ${JSON.stringify(ids)}`);
      try {
        await page.setViewportSize(DESKTOP);
        await page.goto(`/dashboards/${ids.dashboard}`);
        const card = page.locator(".react-grid-item", { hasText: "HEL-1398 narrow" });
        const note = card.locator(".chart-panel__truncation-note");
        await expect(note).toBeVisible({ timeout: 20_000 });
        await expect(note).toContainText("rows");
        await expect(note).not.toContainText("matching");
        await page.goto(`/dashboards/${ids.dashboard}?p.${ids.panel}.c1=East`);
        await expect(note).toContainText("matching rows", { timeout: 20_000 });
        const text = await note.innerText();
        console.log(`[HEL-1398 matching ${theme}] ${JSON.stringify(text)}`);
        await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
        await page.mouse.move(0, 0);
        await page.waitForTimeout(800);
        await page.screenshot({ path: evidencePath("HEL-1398", `matching-rows-${theme}.png`) });
      } finally {
        await deleteExact(request, `/api/dashboards/${ids.dashboard}`);
        await deleteExact(request, `/api/pipelines/${ids.pipeline}`);
        await deleteExact(request, `/api/data-sources/${ids.source}`);
      }
    });
  });
}
