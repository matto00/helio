import { resolveUploadImageUrl, uploadImageUrl } from "./uploadImageUrl";

// HEL-2104: a mutable base read at call time (the getter), so one file covers both the configured and the empty base.
const mockEnv = { base: "https://api.example.test" };
jest.mock("../config/env", () => ({
  get API_BASE_URL() {
    return mockEnv.base;
  },
}));

const ID = "3f2b8c1e-5a47-4d1e-9c0a-7b6e2d1f4a90";

beforeEach(() => {
  mockEnv.base = "https://api.example.test";
});

describe("uploadImageUrl", () => {
  it("builds the URL against the API origin", () => {
    expect(uploadImageUrl(ID)).toBe(`https://api.example.test/api/uploads/image/${ID}`);
  });

  it("is root-relative when no API base is configured", () => {
    mockEnv.base = "";
    expect(uploadImageUrl(ID)).toBe(`/api/uploads/image/${ID}`);
  });
});

describe("resolveUploadImageUrl", () => {
  const expected = `https://api.example.test/api/uploads/image/${ID}`;

  it("resolves a root-relative upload path to the API origin", () => {
    expect(resolveUploadImageUrl(`/api/uploads/image/${ID}`)).toBe(expected);
  });

  it("resolves a helio upload ref to the API origin", () => {
    expect(resolveUploadImageUrl(`helio://uploads/image/${ID}`)).toBe(expected);
  });

  it.each([
    ["an absolute URL", "https://example.com/logo.png"],
    ["a non-upload path", "/api/other/thing"],
    ["a protocol-relative URL", "//evil.com/x"],
    ["a dot-dot id", "/api/uploads/image/.."],
    ["a dot id", "helio://uploads/image/."],
    ["an id with a slash", "/api/uploads/image/a/b"],
    ["a helio ref with a slash id", "helio://uploads/image/a/b"],
    ["a query", `/api/uploads/image/${ID}?x=1`],
    ["a hash", `/api/uploads/image/${ID}#frag`],
    ["an empty id", "/api/uploads/image/"],
  ])("leaves %s unchanged", (_label, url) => {
    expect(resolveUploadImageUrl(url)).toBe(url);
  });

  it("returns root-relative paths when no API base is configured", () => {
    mockEnv.base = "";
    expect(resolveUploadImageUrl(`/api/uploads/image/${ID}`)).toBe(`/api/uploads/image/${ID}`);
    expect(resolveUploadImageUrl(`helio://uploads/image/${ID}`)).toBe(`/api/uploads/image/${ID}`);
  });
});
