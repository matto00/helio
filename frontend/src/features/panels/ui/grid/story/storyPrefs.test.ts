import { clearStoryArrangements, isStoryPanelsEnabled } from "./storyPrefs";

// HEL-2028 D7: automatic grouping is on by default on every surface; only an explicit "off" opts out.
describe("isStoryPanelsEnabled", () => {
  afterEach(() => window.localStorage.removeItem("helio.storyPanels"));

  it("is on when the flag is unset", () => {
    expect(isStoryPanelsEnabled()).toBe(true);
  });

  it("is off only for an explicit off", () => {
    window.localStorage.setItem("helio.storyPanels", "off");
    expect(isStoryPanelsEnabled()).toBe(false);
  });

  it("is on for an explicit on and for any other value", () => {
    window.localStorage.setItem("helio.storyPanels", "on");
    expect(isStoryPanelsEnabled()).toBe(true);
    window.localStorage.setItem("helio.storyPanels", "true");
    expect(isStoryPanelsEnabled()).toBe(true);
  });

  it("is on when storage is unavailable", () => {
    const spy = jest.spyOn(Storage.prototype, "getItem").mockImplementation(() => {
      throw new Error("denied");
    });
    try {
      expect(isStoryPanelsEnabled()).toBe(true);
    } finally {
      spy.mockRestore();
    }
  });
});

describe("story arrangements on sign-out", () => {
  afterEach(() => window.localStorage.clear());

  it("clearStoryArrangements removes every arrangement key and nothing else", () => {
    window.localStorage.setItem("helio.storyArrangement.d1.rate cut", "overlay");
    window.localStorage.setItem("helio.storyArrangement.d2.other", "stack");
    window.localStorage.setItem("helio.storyPanels", "on");
    window.localStorage.setItem("helio-theme", "dark");
    clearStoryArrangements();
    expect(window.localStorage.getItem("helio.storyArrangement.d1.rate cut")).toBeNull();
    expect(window.localStorage.getItem("helio.storyArrangement.d2.other")).toBeNull();
    expect(window.localStorage.getItem("helio.storyPanels")).toBe("on");
    expect(window.localStorage.getItem("helio-theme")).toBe("dark");
  });

  it("clearAuth runs it through the session reset registry", () => {
    const { store } =
      require("../../../../../store/store") as typeof import("../../../../../store/store");
    const { clearAuth } =
      require("../../../../auth/state/authSlice") as typeof import("../../../../auth/state/authSlice");
    window.localStorage.setItem("helio.storyArrangement.d1.rate cut", "overlay");
    store.dispatch(clearAuth());
    expect(window.localStorage.getItem("helio.storyArrangement.d1.rate cut")).toBeNull();
  });
});
