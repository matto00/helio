import { findFolderToggle, findOpener, focusOpenerOrRoot, scopeOf } from "./moveFocus";

// HEL-2079: the DOM helpers the shared MovePicker uses to find a control again after the move re-rendered its row in
// another folder. Lookups go by marker and item id inside one scope, never by node reference or by name.
function build(html: string): HTMLElement {
  const host = document.createElement("div");
  host.innerHTML = html;
  document.body.appendChild(host);
  return host;
}

afterEach(() => {
  document.body.innerHTML = "";
});

describe("moveFocus", () => {
  it("scopeOf finds the nearest marked scope, else the enclosing table", () => {
    const host = build(
      `<section data-move-scope><ul><li><div id="a"></div></li></ul></section>` +
        `<table id="t"><tbody><tr><td><div id="b"></div></td></tr></tbody></table>` +
        `<p id="c"></p>`,
    );
    expect(scopeOf(host.querySelector("#a")!)).toBe(host.querySelector("section"));
    expect(scopeOf(host.querySelector("#b")!)).toBe(host.querySelector("#t"));
    expect(scopeOf(host.querySelector("#c")!)).toBeNull();
  });

  it("findOpener matches the item id inside the scope only", () => {
    const host = build(
      `<section id="s1" data-move-scope><button data-move-opener="x">one</button></section>` +
        `<section id="s2" data-move-scope><button data-move-opener="x">two</button>` +
        `<button data-move-opener="y">other</button></section>`,
    );
    const second = host.querySelector("#s2")!;
    expect(findOpener(second, "x")?.textContent).toBe("two");
    expect(findOpener(second, "y")?.textContent).toBe("other");
    expect(findOpener(second, "z")).toBeNull();
  });

  it("findFolderToggle matches the folder id inside the scope", () => {
    const host = build(
      `<section id="s" data-move-scope><button data-move-folder="f1">F1</button>` +
        `<button data-move-folder="f2">F2</button></section>`,
    );
    const scope = host.querySelector("#s")!;
    expect(findFolderToggle(scope, "f2")?.textContent).toBe("F2");
    expect(findFolderToggle(scope, null)).toBeNull();
    expect(findFolderToggle(scope, "missing")).toBeNull();
  });

  it("focusOpenerOrRoot focuses the opener when it exists", () => {
    const host = build(
      `<section id="s" data-move-scope><button data-move-opener="x">go</button></section>`,
    );
    focusOpenerOrRoot(host.querySelector("#s")!, "x");
    expect(document.activeElement).toBe(host.querySelector("button"));
  });

  it("focusOpenerOrRoot falls back to the scope root, made programmatically focusable, never body", () => {
    const host = build(`<section id="s" data-move-scope><p>nothing marked</p></section>`);
    const scope = host.querySelector<HTMLElement>("#s")!;
    focusOpenerOrRoot(scope, "gone");
    expect(document.activeElement).toBe(scope);
    expect(scope.getAttribute("tabindex")).toBe("-1");
  });
});
