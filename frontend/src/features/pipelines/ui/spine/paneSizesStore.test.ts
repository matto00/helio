import { paneSizesKey, readPaneSizes, writePaneSizes } from "./paneSizesStore";

// HEL-2033 (design.md D4): per-user local storage; a bad value never breaks the page.

afterEach(() => {
  window.localStorage.clear();
  jest.restoreAllMocks();
});

describe("paneSizesStore", () => {
  it("keys per user", () => {
    expect(paneSizesKey("u1")).toBe("helio.pipelinePaneSizes.u1");
  });

  it("round-trips and keeps users apart", () => {
    writePaneSizes("u1", { spineWidth: 300, editorHeight: 200 });
    expect(readPaneSizes("u1")).toEqual({ spineWidth: 300, editorHeight: 200 });
    expect(readPaneSizes("u2")).toEqual({});
  });

  it("reads and writes nothing without a user id", () => {
    writePaneSizes(null, { spineWidth: 300 });
    expect(window.localStorage.length).toBe(0);
    expect(readPaneSizes(null)).toEqual({});
  });

  it("reads malformed JSON as empty", () => {
    window.localStorage.setItem(paneSizesKey("u1"), "{not json");
    expect(readPaneSizes("u1")).toEqual({});
    window.localStorage.setItem(paneSizesKey("u1"), "[1,2]");
    expect(readPaneSizes("u1")).toEqual({});
  });

  it("drops non-finite or non-numeric fields and keeps the valid ones", () => {
    window.localStorage.setItem(
      paneSizesKey("u1"),
      JSON.stringify({ spineWidth: "wide", outputWidth: null, editorHeight: 180, junk: 1 }),
    );
    expect(readPaneSizes("u1")).toEqual({ editorHeight: 180 });
  });

  it("reads as empty and ignores writes when storage is unavailable", () => {
    jest.spyOn(Storage.prototype, "getItem").mockImplementation(() => {
      throw new Error("denied");
    });
    jest.spyOn(Storage.prototype, "setItem").mockImplementation(() => {
      throw new Error("denied");
    });
    expect(readPaneSizes("u1")).toEqual({});
    expect(() => writePaneSizes("u1", { spineWidth: 300 })).not.toThrow();
  });

  it("deletes the key once every field is reset", () => {
    writePaneSizes("u1", { spineWidth: 300 });
    writePaneSizes("u1", {});
    expect(window.localStorage.getItem(paneSizesKey("u1"))).toBeNull();
  });
});
