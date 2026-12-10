import { clearStoryArrangements, isStoryPanelsEnabled } from "./storyPrefs";

describe("isStoryPanelsEnabled (standing constraint C1)", () => {
  afterEach(() => window.localStorage.removeItem("helio.storyPanels"));

  it("is off when the flag is unset", () => {
    expect(isStoryPanelsEnabled()).toBe(false);
  });

  it("is off for an explicit off and for any other value", () => {
    window.localStorage.setItem("helio.storyPanels", "off");
    expect(isStoryPanelsEnabled()).toBe(false);
    window.localStorage.setItem("helio.storyPanels", "true");
    expect(isStoryPanelsEnabled()).toBe(false);
  });

  it("is on only for an explicit on", () => {
    window.localStorage.setItem("helio.storyPanels", "on");
    expect(isStoryPanelsEnabled()).toBe(true);
  });

  it("is off when storage is unavailable", () => {
    const spy = jest.spyOn(Storage.prototype, "getItem").mockImplementation(() => {
      throw new Error("denied");
    });
    try {
      expect(isStoryPanelsEnabled()).toBe(false);
    } finally {
      spy.mockRestore();
    }
  });

  it("is off even where the dev-server default would apply", () => {
    jest.isolateModules(() => {
      jest.doMock("../../../../../config/env", () => ({ IS_DEV: true }));
      const mod = require("./storyPrefs") as typeof import("./storyPrefs");
      expect(mod.isStoryPanelsEnabled()).toBe(false);
    });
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
