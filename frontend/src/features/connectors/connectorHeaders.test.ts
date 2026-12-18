// HEL-1717 task 4.7/4.8: the client-side mirror of the server's D1/D2 header rules, and the normalised
// comparison the Edit modal uses to decide whether to send `config`.

import {
  hasHeaderError,
  headerEntriesFromConfig,
  headerRowError,
  normalizeHeaders,
  sameHeaders,
} from "./connectorHeaders";
import type { ConnectorConfig } from "./types/connector";

const row = (key: string, value = "v") => ({ key, value });

describe("headerEntriesFromConfig", () => {
  it("returns no rows for a config without headers", () => {
    expect(headerEntriesFromConfig({ authType: "none" })).toEqual([]);
  });

  it("shows only string-valued stored entries", () => {
    const entries = headerEntriesFromConfig({
      authType: "bearer",
      defaultHeaders: { "X-S": "s", "X-N": 1, "X-B": true, "X-O": { a: 1 } } as unknown as Record<
        string,
        string
      >,
    });
    expect(entries).toEqual([{ key: "X-S", value: "s" }]);
  });

  it("returns no rows when defaultHeaders is not an object", () => {
    const legacy = (v: unknown) =>
      ({ authType: "none", defaultHeaders: v }) as unknown as ConnectorConfig;
    expect(headerEntriesFromConfig(legacy(["a"]))).toEqual([]);
    expect(headerEntriesFromConfig(legacy(null))).toEqual([]);
  });
});

describe("normalizeHeaders", () => {
  it("trims names and values and drops blank rows", () => {
    expect(
      normalizeHeaders([row("  X-A  ", "  1  "), row("", ""), row("   ", "   "), row("X-B", "2")]),
    ).toEqual({ "X-A": "1", "X-B": "2" });
  });
});

describe("sameHeaders", () => {
  it("ignores order and compares names and values exactly", () => {
    expect(sameHeaders({ A: "1", B: "2" }, { B: "2", A: "1" })).toBe(true);
    expect(sameHeaders({ A: "1" }, { A: "2" })).toBe(false);
    expect(sameHeaders({ A: "1" }, { A: "1", B: "2" })).toBe(false);
  });
});

describe("headerRowError", () => {
  const error = (entries: { key: string; value: string }[], index = 0, reserved?: string) =>
    headerRowError(entries[index], index, entries, reserved);

  it("accepts a valid row and ignores a fully blank row", () => {
    expect(error([row("apollo-require-preflight", "true")])).toBeNull();
    expect(error([row("", "")])).toBeNull();
  });

  it("flags a value with no name", () => {
    expect(error([row("", "orphan")])).not.toBeNull();
  });

  it("flags a name that is not an HTTP token and one over 64 characters", () => {
    expect(error([row("Bad Name")])).toMatch(/Bad Name/);
    expect(error([row("Bad:Name")])).not.toBeNull();
    expect(error([row("X".repeat(65))])).not.toBeNull();
    expect(error([row("X".repeat(64))])).toBeNull();
  });

  it("flags a value over 2048 characters", () => {
    expect(error([row("X-A", "v".repeat(2049))])).not.toBeNull();
    expect(error([row("X-A", "v".repeat(2048))])).toBeNull();
  });

  it("flags a case-insensitive duplicate on both rows as refused, never as last-value-wins", () => {
    const entries = [row("X-Team"), row("x-team")];
    for (const i of [0, 1]) {
      const msg = error(entries, i);
      expect(msg).toMatch(/x-team/i);
      expect(msg).not.toMatch(/last value/i);
    }
  });

  it("flags every reserved name in any case", () => {
    for (const name of [
      "Authorization",
      "host",
      "COOKIE",
      "Content-Length",
      "Transfer-Encoding",
      "te",
    ]) {
      expect(error([row(name)])).toMatch(new RegExp(name, "i"));
    }
  });

  it("flags the api_key header name as reserved only when passed in", () => {
    expect(error([row("X-Api-Key")])).toBeNull();
    expect(error([row("x-api-key")], 0, "X-Api-Key")).toMatch(/x-api-key/i);
  });

  it("flags a Content-Type value that is not a media type", () => {
    expect(error([row("Content-Type", "application/json")])).toBeNull();
    expect(error([row("content-type", "application/vnd.api+json; charset=utf-8")])).toBeNull();
    expect(error([row("Content-Type", "garbage")])).toMatch(/Content-Type/);
  });

  it("agrees with the server on Content-Type parameters: a parameter without a value is refused", () => {
    expect(error([row("Content-Type", "application/json; charset")])).toMatch(/Content-Type/);
    expect(error([row("Content-Type", "application/json; charset=utf-8")])).toBeNull();
    expect(error([row("Content-Type", 'multipart/form-data; boundary="a b"')])).toBeNull();
  });

  it("flags every row past the 20th", () => {
    const entries = Array.from({ length: 21 }, (_, i) => row(`X-H${i}`));
    expect(error(entries, 19)).toBeNull();
    expect(error(entries, 20)).toMatch(/20/);
  });
});

describe("hasHeaderError", () => {
  it("is true when any row has an error and false otherwise", () => {
    expect(hasHeaderError([row("X-A"), row("X-B")])).toBe(false);
    expect(hasHeaderError([row("X-A"), row("authorization")])).toBe(true);
    expect(hasHeaderError([row("", "")])).toBe(false);
  });
});
