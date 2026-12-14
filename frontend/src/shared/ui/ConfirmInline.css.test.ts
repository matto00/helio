import fs from "fs";
import path from "path";

// GUARD (HEL-2054), not a layout proof: jsdom has no layout, so `e2e/hel2054-confirm-row-narrow.spec.ts` is what
// measures the wrap. This only pins the three declarations that make it happen, so a refactor cannot drop one silently.

const css = fs
  .readFileSync(path.join(__dirname, "ConfirmInline.css"), "utf-8")
  .replace(/\/\*[\s\S]*?\*\//g, "");

/** The declaration block of the first rule whose selector list contains `selector`. */
function block(selector: string): string {
  const rules = [...css.matchAll(/([^{}]+)\{([^{}]*)\}/g)];
  const hit = rules.find(([, selectors]) =>
    selectors.split(",").some((s) => s.trim() === selector),
  );
  if (!hit) throw new Error(`no rule for ${selector}`);
  return hit[2];
}

describe("ConfirmInline.css", () => {
  it("lets the row wrap so the button pair drops below the prompt", () => {
    expect(block(".ui-confirm-inline")).toMatch(/flex-wrap:\s*wrap/);
  });

  it("keeps each button label on one line", () => {
    expect(block(".ui-confirm-inline__confirm-btn")).toMatch(/white-space:\s*nowrap/);
    expect(block(".ui-confirm-inline__cancel-btn")).toMatch(/white-space:\s*nowrap/);
  });

  it("moves the pair as one unit that neither shrinks nor wraps", () => {
    const actions = block(".ui-confirm-inline__actions");
    expect(actions).toMatch(/flex-shrink:\s*0/);
    expect(actions).toMatch(/flex-wrap:\s*nowrap/);
  });
});
