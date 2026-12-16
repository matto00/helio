import { createHash } from "crypto";
import fs from "fs";
import path from "path";

// HEL-2161: guards for the Google button's served-by-Helio assets and the stylesheet that wires them. The hashes are
// those of Google's own download (design.md "Assets"): a re-encoded, recoloured or swapped file must fail here.
const UI = __dirname;
const GOOGLE = path.join(UI, "google");
const read = (p: string) => fs.readFileSync(p);
const sha256 = (p: string) => createHash("sha256").update(read(p)).digest("hex");

const LIGHT = "2bc2ae8e4c67de66d74bf1deed12cd8f22981270266a487576b671b0b4df361c";
const DARK = "0da0f2b6250ddbde07200b1d49555111c314fe32bde94c9f7a306227650e50d5";
const OFL = "2b75ef20f13d83a7514aee452c4782c20cdc9ff2dee17600f44d37a06d4fb958";

const css = () => fs.readFileSync(path.join(UI, "GoogleSignInButton.css"), "utf8");

/** Every `selector { body }` block, comments stripped. */
function blocks(text: string): { selector: string; body: string }[] {
  const stripped = text.replace(/\/\*[\s\S]*?\*\//g, "");
  return [...stripped.matchAll(/([^{}]+)\{([^{}]*)\}/g)].map((m) => ({
    selector: m[1].trim(),
    body: m[2],
  }));
}

describe("Google button assets (HEL-2161)", () => {
  it("serves Google's light and dark logo PNGs byte for byte", () => {
    expect(sha256(path.join(GOOGLE, "google-g-light.png"))).toBe(LIGHT);
    expect(sha256(path.join(GOOGLE, "google-g-dark.png"))).toBe(DARK);
  });

  it("ships the OFL text beside the font subset and records its source", () => {
    expect(sha256(path.join(GOOGLE, "OFL.txt"))).toBe(OFL);
    expect(
      read(path.join(GOOGLE, "google-sans-medium-ascii.woff2")).subarray(0, 4).toString(),
    ).toBe("wOF2");
    expect(fs.readFileSync(path.join(GOOGLE, "SOURCE.md"), "utf8")).toContain("d4eb0460");
  });
});

describe("GoogleSignInButton.css (HEL-2161)", () => {
  it("loads nothing from another origin", () => {
    const code = css().replace(/\/\*[\s\S]*?\*\//g, "");
    expect(code).not.toMatch(/https?:\/\//);
    expect(code).not.toMatch(/@import/);
  });

  it("keeps the font file from becoming a data: URL (the policy forbids data: fonts)", () => {
    const face = css()
      .match(/@font-face\s*{[^}]*}/g)
      ?.find((f) => f.includes('"Google Sans"'));
    expect(face).toBeDefined();
    expect(face).toMatch(
      /url\(\s*["']?\.\/google\/google-sans-medium-ascii\.woff2\?no-inline["']?\s*\)/,
    );
    expect(face).toMatch(/font-weight:\s*500/);
  });

  it("declares a metric-matched fallback face and puts Google Sans first in the stack", () => {
    expect(css()).toMatch(/font-family:\s*"Google Sans Fallback"/);
    expect(css()).toMatch(/size-adjust:\s*106\.81%/);
    expect(css()).toMatch(
      /font-family:\s*"Google Sans",\s*"Google Sans Fallback",\s*var\(--font-sans\)/,
    );
  });

  it("maps the light logo to the app's light theme and the dark logo to its dark theme", () => {
    const withLogo = (name: string) =>
      blocks(css()).filter((b) => b.body.includes(`google/${name}`));
    const light = withLogo("google-g-light.png");
    const dark = withLogo("google-g-dark.png");
    expect(light).toHaveLength(1);
    expect(dark).toHaveLength(1);
    expect(light[0].selector).not.toContain("dark");
    expect(dark[0].selector).toContain('[data-theme="dark"]');
    // the dark rule must not also carry the light file, and vice versa
    expect(dark[0].body).not.toContain("google-g-light");
    expect(light[0].body).not.toContain("google-g-dark");
  });

  it("uses Google's specified fills, strokes and text colours", () => {
    const text = css().toLowerCase();
    for (const value of ["#ffffff", "#747775", "#1f1f1f", "#131314", "#8e918f", "#e3e3e3"]) {
      expect(text).toContain(value);
    }
  });
});

describe("auth.css after HEL-2161", () => {
  const auth = () => fs.readFileSync(path.join(UI, "auth.css"), "utf8");

  it("no longer styles the old Google button", () => {
    expect(auth().includes("auth-google-btn")).toBe(false);
  });

  it("keeps the consent page's secondary button recipe", () => {
    expect(auth().includes(".auth-secondary-btn")).toBe(true);
  });
});
