import { renderHook } from "@testing-library/react";

import { NEAR_BOTTOM_PX, useStickToBottom } from "./useStickToBottom";

// HEL-2039 -- jsdom cannot lay out, so the scroll container is a fake: scrollHeight/clientHeight are mutable numbers and
// scrollTop is a clamped property. The hook is the only thing under test; the real layout is proven by
// e2e/hel2039-chat-opens-at-latest.spec.ts. Tests named "GUARD" pass against a do-nothing hook; the mutation that turns
// each red is named in its comment.

class FakeResizeObserver {
  static instances: FakeResizeObserver[] = [];
  disconnected = false;
  constructor(private readonly callback: () => void) {
    FakeResizeObserver.instances.push(this);
  }
  observe() {}
  unobserve() {}
  disconnect() {
    this.disconnected = true;
  }
  fire() {
    if (!this.disconnected) this.callback();
  }
}

function fireResize() {
  FakeResizeObserver.instances.forEach((o) => o.fire());
}

interface Fake {
  container: HTMLDivElement;
  root: HTMLDivElement;
  setSize: (scrollHeight: number, clientHeight?: number) => void;
  top: () => number;
  /** A user (or the browser) moves the scroll position and a scroll event follows. */
  userScrollTo: (top: number) => void;
  /** Dispatch a scroll event without changing scrollTop (content changed size under it). */
  scrollEvent: () => void;
  listeners: { add: number; remove: number };
}

function makeFake(scrollHeight: number, clientHeight: number, overflowY = "auto"): Fake {
  const container = document.createElement("div");
  container.style.overflowY = overflowY;
  const root = document.createElement("div");
  container.appendChild(root);
  document.body.appendChild(container);
  let sh = scrollHeight;
  let ch = clientHeight;
  let top = 0;
  const clamp = (n: number) => Math.max(0, Math.min(n, sh - ch));
  Object.defineProperty(container, "scrollHeight", { configurable: true, get: () => sh });
  Object.defineProperty(container, "clientHeight", { configurable: true, get: () => ch });
  Object.defineProperty(container, "scrollTop", {
    configurable: true,
    get: () => top,
    set: (n: number) => {
      top = clamp(n);
    },
  });
  const listeners = { add: 0, remove: 0 };
  const add = container.addEventListener.bind(container);
  const remove = container.removeEventListener.bind(container);
  container.addEventListener = ((...args: Parameters<typeof add>) => {
    if (args[0] === "scroll") listeners.add += 1;
    add(...args);
  }) as typeof container.addEventListener;
  container.removeEventListener = ((...args: Parameters<typeof remove>) => {
    if (args[0] === "scroll") listeners.remove += 1;
    remove(...args);
  }) as typeof container.removeEventListener;
  return {
    container,
    root,
    setSize: (nextScrollHeight, nextClientHeight) => {
      sh = nextScrollHeight;
      if (nextClientHeight !== undefined) ch = nextClientHeight;
      top = clamp(top);
    },
    top: () => top,
    userScrollTo: (n) => {
      top = clamp(n);
      container.dispatchEvent(new Event("scroll"));
    },
    scrollEvent: () => container.dispatchEvent(new Event("scroll")),
    listeners,
  };
}

function mount(fake: Fake, key: string | null) {
  const ref = { current: fake.root as HTMLElement | null };
  return renderHook(({ openKey }) => useStickToBottom(ref, openKey), {
    initialProps: { openKey: key },
  });
}

describe("useStickToBottom", () => {
  beforeEach(() => {
    FakeResizeObserver.instances = [];
    (globalThis as unknown as { ResizeObserver: unknown }).ResizeObserver = FakeResizeObserver;
  });
  afterEach(() => {
    document.body.replaceChildren();
    delete (globalThis as unknown as { ResizeObserver?: unknown }).ResizeObserver;
  });

  it("lands at the true end of the container when a conversation opens", () => {
    const fake = makeFake(5000, 700);
    mount(fake, "a");
    expect(fake.top()).toBe(4300);
  });

  it("GUARD: does nothing while no conversation is loaded (null key) (mutation: scroll to the end on attach regardless of key)", () => {
    const fake = makeFake(5000, 700);
    mount(fake, null);
    expect(fake.top()).toBe(0);
  });

  it("GUARD: a same-id reload (a, null, a) neither re-pins nor scrolls an unpinned reader (mutation: re-pin on every key change)", () => {
    const fake = makeFake(1500, 500);
    const { rerender } = mount(fake, "a");
    fake.userScrollTo(300);
    rerender({ openKey: null });
    rerender({ openKey: "a" });
    fake.setSize(2500);
    fireResize();
    expect(fake.top()).toBe(300);
  });

  it("re-lands at the end on a switch to a conversation of the same length", () => {
    const fake = makeFake(5000, 700);
    const { rerender } = mount(fake, "a");
    fake.userScrollTo(0);
    fake.setSize(5000, 700);
    rerender({ openKey: "b" });
    expect(fake.top()).toBe(4300);
  });

  it("follows content that grows below while pinned", () => {
    const fake = makeFake(5000, 700);
    mount(fake, "a");
    fake.setSize(5600);
    fireResize();
    expect(fake.top()).toBe(4900);
  });

  it("binds to a container that does not overflow at open, then follows it once it grows", () => {
    // Mutation: choosing the container by "currently overflows" skips this one, so nothing is ever written.
    const fake = makeFake(500, 500);
    mount(fake, "a");
    expect(fake.listeners.add).toBe(1);
    fake.setSize(1500);
    fireResize();
    expect(fake.top()).toBe(1000);
  });

  it("follows to the new end when the content grew between the hook's write and its scroll event", () => {
    // Mutation: a distance-only pin rule evaluated on every scroll event unpins here (distance 300 > threshold).
    const fake = makeFake(1500, 500);
    mount(fake, "a");
    expect(fake.top()).toBe(1000);
    fake.setSize(1500 + NEAR_BOTTOM_PX + 204);
    fake.scrollEvent();
    fireResize();
    expect(fake.top()).toBe(1300);
  });

  it("keeps a pinned reader pinned through a shrink and regrow", () => {
    // Proof of the follow after a shrink (red on the do-nothing hook; mutation: drop the pinned follow in the observer).
    const fake = makeFake(1500, 500);
    mount(fake, "a");
    fake.setSize(700);
    fake.scrollEvent();
    fireResize();
    fake.setSize(1500);
    fireResize();
    expect(fake.top()).toBe(1000);
  });

  it("re-pins when the reader comes back near the bottom", () => {
    const fake = makeFake(1500, 500);
    mount(fake, "a");
    fake.userScrollTo(200);
    fake.setSize(1800);
    fireResize();
    expect(fake.top()).toBe(200);
    fake.userScrollTo(1300 - NEAR_BOTTOM_PX + 10);
    fake.setSize(2000);
    fireResize();
    expect(fake.top()).toBe(1500);
  });

  it("GUARD: a reader who scrolled up past the threshold is not moved by later growth (mutation: never unpin)", () => {
    const fake = makeFake(1500, 500);
    mount(fake, "a");
    fake.userScrollTo(300);
    fake.setSize(2500);
    fireResize();
    expect(fake.top()).toBe(300);
  });

  it("GUARD: disconnects the observer and the scroll listener on unmount (mutation: drop the cleanup)", () => {
    const fake = makeFake(1500, 500);
    const { unmount } = mount(fake, "a");
    unmount();
    expect(FakeResizeObserver.instances.every((o) => o.disconnected)).toBe(true);
    expect(fake.listeners.remove).toBe(fake.listeners.add);
  });
});
