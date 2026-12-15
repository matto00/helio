import { UNTITLED_PANEL_TITLE, panelDisplayTitle } from "./panelDisplayTitle";

describe("panelDisplayTitle", () => {
  it.each([[null], [undefined], [""], ["   "], ["\t\n"]])("falls back for %j", (title) => {
    expect(panelDisplayTitle(title)).toBe(UNTITLED_PANEL_TITLE);
    expect(UNTITLED_PANEL_TITLE).toBe("Untitled panel");
  });

  it("trims a padded title", () => {
    expect(panelDisplayTitle("  Revenue  ")).toBe("Revenue");
  });

  it("returns a normal title unchanged, including the stored default", () => {
    expect(panelDisplayTitle("Revenue")).toBe("Revenue");
    expect(panelDisplayTitle("Untitled Panel")).toBe("Untitled Panel");
  });
});
