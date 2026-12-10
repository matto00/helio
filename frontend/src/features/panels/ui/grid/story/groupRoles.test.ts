import { defaultGroupRoles, resolveGroupRole, type RoleMember } from "./groupRoles";

const mem = (id: string, type: RoleMember["type"], outputKind?: string): RoleMember => ({
  id,
  type,
  outputKind,
});

describe("defaultGroupRoles", () => {
  it("image is the hero, markdown the body (the news-overview pair)", () => {
    expect(defaultGroupRoles([mem("img", "image"), mem("md", "markdown")])).toEqual({
      img: "hero",
      md: "body",
    });
  });

  it("a single-value metric is a headline; table and collection are detail; insight is body", () => {
    expect(
      defaultGroupRoles([
        mem("k", "output", "metric"),
        mem("t", "output", "table"),
        mem("c", "output", "collection"),
        mem("i", "output", "insight"),
      ]),
    ).toEqual({ k: "headline", t: "detail", c: "detail", i: "body" });
  });

  it("with no image the first chart is the hero and later charts are supporting", () => {
    expect(
      defaultGroupRoles([mem("a", "output", "chart"), mem("b", "output", "timeline")]),
    ).toEqual({ a: "hero", b: "supporting" });
  });

  it("with an image, every chart is supporting", () => {
    expect(defaultGroupRoles([mem("img", "image"), mem("a", "output", "chart")])).toEqual({
      img: "hero",
      a: "supporting",
    });
  });

  it("anything else (form, divider, unloaded Output) is supporting", () => {
    expect(defaultGroupRoles([mem("f", "form"), mem("o", "output")])).toEqual({
      f: "supporting",
      o: "supporting",
    });
  });
});

describe("resolveGroupRole", () => {
  it("a stored role wins over the default", () => {
    expect(resolveGroupRole("detail", "hero")).toBe("detail");
    expect(resolveGroupRole(undefined, "hero")).toBe("hero");
  });
});
