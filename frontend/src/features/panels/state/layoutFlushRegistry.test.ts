import { flushLayoutNow, setLayoutFlush } from "./layoutFlushRegistry";

describe("layoutFlushRegistry", () => {
  afterEach(() => setLayoutFlush(null));

  it("resolves ok when no desktop grid has registered a flush", async () => {
    await expect(flushLayoutNow()).resolves.toBe("ok");
  });

  it("returns what the registered flush resolves to, ok or failed", async () => {
    setLayoutFlush(() => Promise.resolve("failed"));
    await expect(flushLayoutNow()).resolves.toBe("failed");
    setLayoutFlush(() => Promise.resolve("ok"));
    await expect(flushLayoutNow()).resolves.toBe("ok");
  });

  it("a flush that throws is a failed flush, never an unhandled rejection", async () => {
    setLayoutFlush(() => Promise.reject(new Error("network")));
    await expect(flushLayoutNow()).resolves.toBe("failed");
  });

  it("an older registration cannot clear a newer one", async () => {
    const first = jest.fn(() => Promise.resolve("ok" as const));
    const second = jest.fn(() => Promise.resolve("failed" as const));
    const clearFirst = setLayoutFlush(first);
    setLayoutFlush(second);
    clearFirst();
    await expect(flushLayoutNow()).resolves.toBe("failed");
    expect(first).not.toHaveBeenCalled();
  });
});
