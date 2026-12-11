import { PaneSizeStore } from "./PaneSizeStore";
import { paneSizesKey, readPaneSizes, writePaneSizes } from "./paneSizesStore";

// HEL-2033 (final gate, CR1): a user resize of one pane must never spend a neighbour's stale stored size.

function rect(width: number, height = 600): DOMRect {
  return {
    width,
    height,
    top: 0,
    left: 0,
    right: width,
    bottom: height,
    x: 0,
    y: 0,
    toJSON: () => ({}),
  };
}

function mountBody(bodyWidth = 1280) {
  const body = document.createElement("div");
  const spine = document.createElement("aside");
  spine.className = "spine-body__spine";
  const output = document.createElement("div");
  output.className = "spine-body__live-output";
  body.append(spine, output);
  document.body.appendChild(body);
  jest.spyOn(body, "getBoundingClientRect").mockReturnValue(rect(bodyWidth));
  jest.spyOn(spine, "getBoundingClientRect").mockReturnValue(rect(273));
  jest.spyOn(output, "getBoundingClientRect").mockReturnValue(rect(383));
  return body;
}

afterEach(() => {
  window.localStorage.clear();
  document.body.replaceChildren();
  jest.restoreAllMocks();
});

describe("PaneSizeStore commit", () => {
  it("re-bases a neighbour's stored size to its applied size, so a window shrink is not undone by a later drag", () => {
    writePaneSizes("u1", { outputWidth: 636 });
    const store = new PaneSizeStore();
    // A 1000px body leaves the Output 1000 - 273 - 320 = 407px: its stored 636 is clamped to that.
    store.attach(mountBody(1000), "u1", "column");
    expect(store.snapshot("output").applied).toBe(407);
    store.commit("spine", 213);
    const stored = readPaneSizes("u1");
    expect(stored.spineWidth).toBe(213);
    expect(stored.outputWidth).toBe(407);
    expect(window.localStorage.getItem(paneSizesKey("u1"))).toContain("407");
  });

  it("keeps a neighbour's stored size when nothing has clamped it (a wider window still restores it)", () => {
    writePaneSizes("u1", { outputWidth: 383 });
    const store = new PaneSizeStore();
    store.attach(mountBody(), "u1", "column");
    store.commit("spine", 213);
    expect(readPaneSizes("u1").outputWidth).toBe(383);
  });
});
