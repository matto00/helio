import { readdirSync, readFileSync, statSync } from "node:fs";
import { join, relative } from "node:path";

// Task 3.3 (HEL-2030): a surface that paints an opaque `--app-bg` / `--panel-surface` over the canvas (a sticky table
// header, an overflow-pinned cell) must lay the canvas's own layer over that fill, or it shows as a flat hole on the
// Dots, Tonal and Grain canvases. These are CSS-level checks (jsdom does not cascade stylesheets): the token
// definitions, and that every opaque painter either lays a canvas layer or is on the recorded, justified exclusion list
// (openspec/changes/audit-minor-redesign/opaque-painters.md).

const SRC = join(__dirname, "..");
const canvasCss = readFileSync(join(__dirname, "App.canvas.css"), "utf8");

function cssFiles(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) return name === "node_modules" ? [] : cssFiles(path);
    return name.endsWith(".css") ? [path] : [];
  });
}

/** Rule blocks (selector + declarations) that paint `--app-bg` or `--panel-surface` as a background, plain strings. */
function opaquePainters(): { file: string; selector: string; body: string }[] {
  const found: { file: string; selector: string; body: string }[] = [];
  for (const file of cssFiles(SRC)) {
    const text = readFileSync(file, "utf8").replace(/\/\*[\s\S]*?\*\//g, "");
    const rule = /([^{}]+)\{([^{}]*)\}/g;
    for (let m = rule.exec(text); m !== null; m = rule.exec(text)) {
      const body = m[2];
      if (/background(-color)?:\s*var\(--(app-bg|panel-surface)\b[^;]*;/.test(body)) {
        found.push({ file: relative(SRC, file), selector: m[1].trim().split("\n")[0], body });
      }
    }
  }
  return found;
}

const LAYERED = /background-image:\s*var\(--canvas-fill-layer,\s*none\)/;

/** Opaque painters that are deliberately NOT layered, with the reason. */
const EXCLUDED: Record<string, string> = {
  // Outside `.app-content`: the canvas style paints only the work area.
  "app/shell/AppRail.css": "the rail is outside .app-content",
  "landing/landing.nav.css": "the landing page has no canvas",
  "theme/theme.base.css": "the body's own canvas colour, the base the canvas layers sit on",
  "features/auth/ui/auth.css": "the sign-in screen has no canvas",
  "features/settings/ui/CanvasStylePicker.css":
    "the swatch tile paints the option itself over its base",
  "features/dashboards/ui/DashboardAppearanceEditor.css":
    "the texture swatch tile paints the option itself (base plus the dashboard texture tile), as the Canvas swatch does",
  // HEL-2120: the text plates on a custom dashboard background are opaque by design (design.md D1): a fill layer under
  // the text is the thin-margin case, and `e2e/hel2120-text-contrast-*.spec.ts` asserts the plate is uniform.
  "app/App.dashboardCanvas.css":
    "the text plates (empty state, refresh line, chip row) are a plain opaque --app-bg with no layer under the text",
  // Edit-mode / drag / resize cards paint `--app-surface` (a card), not the canvas.
  "features/panels/ui/grid/PanelGrid.layout.css":
    "a card surface or the panel's own colour, not the canvas",
};

describe("canvas fill layers (task 3.3)", () => {
  it("defines the fill layer for dots and grain, and the dot field's size", () => {
    expect(canvasCss).toMatch(
      /:root\[data-canvas="dots"\]\s*\{[^}]*--canvas-fill-layer:[^;]*radial-gradient/,
    );
    expect(canvasCss).toMatch(
      /:root\[data-canvas="dots"\]\s*\{[^}]*--canvas-fill-size:\s*26px 26px/,
    );
    expect(canvasCss).toMatch(
      /:root\[data-canvas="grain"\]\s*\{[^}]*--canvas-fill-layer:\s*var\(--canvas-grain\)/,
    );
  });

  it("defines no fill layer for tonal or plain (position dependent / nothing to match)", () => {
    expect(canvasCss).not.toMatch(/\[data-canvas="tonal"\]\s*\{[^}]*--canvas-fill-layer/);
    expect(canvasCss).not.toMatch(/\[data-canvas="plain"\]\s*\{[^}]*--canvas-fill-layer/);
  });

  it("clears the layer under a user-chosen dashboard background", () => {
    expect(canvasCss).toMatch(
      /\.app-shell\[data-dashboard-canvas\]\s*\{[^}]*--canvas-fill-layer:\s*none/,
    );
  });

  it("every opaque --app-bg / --panel-surface painter lays a canvas layer or is on the exclusion list", () => {
    const unlayered = opaquePainters().filter(
      (p) => !LAYERED.test(p.body) && !(p.file in EXCLUDED),
    );
    expect(unlayered.map((p) => `${p.file}: ${p.selector}`)).toEqual([]);
  });

  it("the sticky audit header, pinned cells and spine chrome all lay the fill layer", () => {
    const read = (f: string) => readFileSync(join(SRC, f), "utf8");
    for (const f of [
      "features/audit/ui/AuditEventTable.css",
      "features/connectors/ui/ConnectorsPage.css",
      "features/settings/ui/ApiTokensSection.css",
      "features/pipelines/ui/spine/PipelineSpine.layout.css",
      "features/pipelines/ui/spine/PipelineSpine.rowMenu.css",
      "shared/ui/DataGrid.frame.css",
    ]) {
      expect(read(f)).toContain("var(--canvas-fill-layer, none)");
    }
  });

  it("each tone-coloured pinned cell rule layers the fill layer between the wash and the panel surface", () => {
    const css = readFileSync(join(SRC, "features/panels/ui/renderers/TableRenderer.css"), "utf8");
    const pinned = css.match(
      /linear-gradient\(var\(--app-(\w+)-surface\), var\(--app-\1-surface\)\),\s*var\(--canvas-fill-layer, none\) 0 0 \/ var\(--canvas-fill-size, auto\),\s*var\(--canvas-pinned-bg, var\(--panel-surface, var\(--app-surface\)\)\)/g,
    );
    // success, warning and error, each as a row rule and a cell rule.
    expect(pinned).toHaveLength(6);
    expect(css).not.toMatch(
      /linear-gradient\(var\(--app-\w+-surface\), var\(--app-\w+-surface\)\),\s*var\(--panel-surface/,
    );
  });
});
