import { connectionTestErrorText } from "./connectionTestErrorText";

describe("connectionTestErrorText (HEL-1025)", () => {
  it("returns the server's readable message for a failed test", () => {
    expect(connectionTestErrorText({ ok: false, error: "The server answered HTTP 404." })).toBe(
      "The server answered HTTP 404.",
    );
  });

  it("falls back to one generic line when a failed test carries no message", () => {
    expect(connectionTestErrorText({ ok: false, error: null })).toBe("The connection test failed.");
  });

  it("gives the thrown-request text when there is no result", () => {
    expect(connectionTestErrorText(undefined)).toBe(
      "The connection test could not run. Try again.",
    );
  });
});
