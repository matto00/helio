import { isAnotherOrigin, originOf, sameOrigin } from "./connectorOrigin";

describe("a numeric host", () => {
  // The server keeps these as written (`SecretDestinationSpec` has the same rows); the browser's `URL` rewrites them.
  it.each([
    ["https://010.0.0.1/v1", "https://8.0.0.1", "https://010.0.0.1"],
    ["https://0x7F.0.0.1", "https://127.0.0.1", "https://0x7f.0.0.1"],
    ["https://2130706433", "https://127.0.0.1", "https://2130706433"],
    ["https://127.1", "https://127.0.0.1", "https://127.1"],
    ["https://user:pw@010.0.0.1:8443/v1", "https://8.0.0.1:8443", "https://010.0.0.1:8443"],
    ["  HTTPS://010.0.0.1:443?q=1", "https://8.0.0.1", "https://010.0.0.1"],
  ])("%s is named as written and is not %s", (written, rewritten, named) => {
    expect(originOf(written)).toBe(named);
    expect(sameOrigin(written, rewritten)).toBe(false);
    expect(isAnotherOrigin(rewritten, written)).toBe(true);
    expect(sameOrigin(written, written)).toBe(true);
  });

  it("is the same address with another path, port spelled out or not", () => {
    expect(sameOrigin("https://010.0.0.1/v1", "https://010.0.0.1:443/v2")).toBe(true);
  });
});

describe("any other host is named as the browser names it", () => {
  it.each([
    ["HTTPS://API.Example.INVALID:443/v1", "https://api.example.invalid"],
    ["http://10.0.0.1:8080/v1", "http://10.0.0.1:8080"],
    ["https://someone:made-up@api.example.invalid/v1", "https://api.example.invalid"],
    ["https://[2001:DB8:0::1]:8443/v1", "https://[2001:db8::1]:8443"],
    ["https://bücher.example", "https://xn--bcher-kva.example"],
  ])("%s", (url, named) => {
    expect(originOf(url)).toBe(named);
  });

  it.each(["", "https://", "not a url", "https://api.test:notaport"])(
    "keeps the text of %j and matches nothing",
    (bad) => {
      expect(originOf(bad)).toBe(bad);
      expect(sameOrigin(bad, bad)).toBe(false);
      expect(isAnotherOrigin("https://api.example.invalid", bad)).toBe(false);
    },
  );
});
