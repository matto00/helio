import { expect, type Locator, type Page } from "@playwright/test";
import { bisectHitExtent } from "../touchTargetProbe";
import { SIZES } from "./seed";

export const sheet = (page: Page) => page.getByRole("dialog", { name: "Step editor" });
export const navTop = (page: Page) =>
  page
    .getByRole("navigation", { name: "Primary" })
    .evaluate((el) => el.getBoundingClientRect().top);

export interface Rect {
  top: number;
  bottom: number;
  left: number;
  right: number;
}
export const rectOf = (locator: Locator): Promise<Rect> =>
  locator.evaluate((el) => {
    const r = el.getBoundingClientRect();
    return { top: r.top, bottom: r.bottom, left: r.left, right: r.right };
  });

// ---- AC1: fit -----------------------------------------------------------------------------------------------

/** The Steps tab at scrollTop 0 shows the source card, every step row and every Output card, fully inside the
 *  scroller and above the floating action bar. Returns the measurements for the evidence file. */
export async function assertFits(page: Page) {
  const body = page.locator(".mobile-body");
  expect(await body.evaluate((el) => el.scrollTop)).toBe(0);
  const scroller = await rectOf(body);
  const barTop = (await rectOf(page.locator(".mobile-actions"))).top;
  const items = {
    source: page.locator(".spine-source-card"),
    rows: page.locator(".spine-row"),
    outputs: page.locator(".spine-output-card"),
  };
  expect(await items.rows.count()).toBe(3);
  expect(await items.outputs.count()).toBe(1);
  const measured: Record<string, Rect> = {};
  const check = async (name: string, locator: Locator) => {
    const r = await rectOf(locator);
    measured[name] = r;
    expect(r.top, `${name} starts inside the scroller`).toBeGreaterThanOrEqual(scroller.top - 0.5);
    expect(r.bottom, `${name} ends inside the scroller`).toBeLessThanOrEqual(scroller.bottom + 0.5);
    expect(r.bottom, `${name} ends above the action bar`).toBeLessThanOrEqual(barTop + 0.5);
  };
  await check("source", items.source);
  for (let i = 0; i < 3; i++) await check(`row${i + 1}`, items.rows.nth(i));
  await check("output", items.outputs.first());
  return { scroller, barTop, ...measured };
}

// ---- AC4 helper -----------------------------------------------------------------------------------------------

/** Asserts every visible interactive element in `scope` has a >=44px hit area on both axes; returns how many it
 *  measured. Failures are collected so one run names every offender. */
export async function sweepFloor(
  page: Page,
  scope: Locator,
  label: string,
  allowEmpty = false,
  sink?: string[],
) {
  const handles = await scope
    .locator(
      "a[href], button, [role=tab], [role=combobox], input:not([type=hidden]), select, textarea, [role=menuitem]",
    )
    .all();
  let measured = 0;
  const failures: string[] = [];
  for (const el of handles) {
    if (!(await el.isVisible())) continue;
    const box = await el.boundingBox();
    if (!box || box.width < 2 || box.height < 2) continue;
    // A checkbox or radio is touched through its label (the native box is 14px): measure the label's hit area.
    const isToggle = await el.evaluate((node) =>
      node.matches("input[type=checkbox], input[type=radio]"),
    );
    if (isToggle) {
      const labelBox = el.locator("xpath=ancestor::label[1]");
      if ((await labelBox.count()) === 0) {
        failures.push(`${label}: a bare checkbox/radio has no label to touch`);
        continue;
      }
      await labelBox.evaluate((n) => n.scrollIntoView({ block: "center" }));
      for (const axis of ["x", "y"] as const) {
        try {
          await bisectHitExtent(page, labelBox, axis);
        } catch (err) {
          failures.push(
            `${label}: checkbox label ${axis}: ${(err as Error).message.split("\n")[0]}`,
          );
        }
      }
      measured += 1;
      continue;
    }
    // Centre it in its scroller: a 44px expander at the very edge of a scroll viewport is cut by the viewport, which
    // is scrolling, not a tap-target defect.
    await el.evaluate((n) => n.scrollIntoView({ block: "center" }));
    const name =
      (await el.getAttribute("aria-label")) ?? ((await el.textContent()) ?? "").trim().slice(0, 28);
    // C8: the real tap area, by elementFromPoint bisection on both axes, for every control (selects, inputs and
    // labels included): a painted box is not a hit area when a neighbour's expander overlaps it.
    for (const axis of ["x", "y"] as const) {
      try {
        await bisectHitExtent(page, el, axis);
      } catch (err) {
        failures.push(`${label}: "${name}" ${axis}: ${(err as Error).message.split("\n")[0]}`);
      }
    }
    measured += 1;
  }
  if (!allowEmpty) {
    expect(measured, `${label}: the sweep measured controls`).toBeGreaterThan(0);
  }
  if (sink) sink.push(...failures);
  else expect(failures, failures.join("\n")).toEqual([]);
  return measured;
}

export type Viewport = (typeof SIZES)[number];

/** Which of the two heavy sweeps a registration includes (HEL-1789: the 375 sweeps are two spec files, so each calls one). */
export type SweepKind = "c8" | "maximal";
