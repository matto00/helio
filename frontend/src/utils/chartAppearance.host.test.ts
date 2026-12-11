import { resolveChartTheme } from "./chartAppearance";

// HEL-2029 D4 carrier, chart read site: with a host element the chart theme reads textMuted from `--app-text-muted` and the
// tones from `--panel-tone-*` (falling back to `--app-*`) off the HOST's computed style, so the adapted values a dashboard
// canvas re-binds on the card reach reference-line and axis labels. With no argument it reads the root exactly as before.

describe("resolveChartTheme(host)", () => {
  afterEach(() => {
    document.documentElement.removeAttribute("style");
    document.body.innerHTML = "";
  });

  it("reads --panel-tone-* and --app-text-muted from the host", () => {
    document.documentElement.style.setProperty("--app-success", "#166d43");
    document.documentElement.style.setProperty("--app-text-muted", "#645e56");
    const host = document.createElement("div");
    host.style.setProperty("--panel-tone-success", "#0d4a2c");
    host.style.setProperty("--app-text-muted", "#3a3631");
    document.body.appendChild(host);
    const tokens = resolveChartTheme(host);
    expect(tokens.success).toBe("#0d4a2c");
    expect(tokens.textMuted).toBe("#3a3631");
  });

  it("falls back to --app-* tones when the host has no --panel-tone-*", () => {
    document.documentElement.style.setProperty("--app-warning", "#85551a");
    const host = document.createElement("div");
    document.body.appendChild(host);
    expect(resolveChartTheme(host).warning).toBe("#85551a");
  });

  it("with no host reads the root only, ignoring any --panel-tone-*", () => {
    document.documentElement.style.setProperty("--app-success", "#166d43");
    const host = document.createElement("div");
    host.style.setProperty("--panel-tone-success", "#0d4a2c");
    document.body.appendChild(host);
    expect(resolveChartTheme().success).toBe("#166d43");
  });
});
