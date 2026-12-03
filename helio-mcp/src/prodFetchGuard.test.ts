/** HEL-1561 -- the jest setup guard makes any helio-mcp test fetch to the production API host fail, with no request sent. */
describe("production fetch guard", () => {
  it("rejects a fetch to api.helioapp.dev naming the host", async () => {
    await expect(fetch("https://api.helioapp.dev/api/dashboards")).rejects.toThrow(
      /api\.helioapp\.dev/,
    );
  });

  it("rejects it for a URL object and a Request too", async () => {
    await expect(fetch(new URL("https://api.helioapp.dev/x"))).rejects.toThrow(
      /api\.helioapp\.dev/,
    );
    await expect(fetch(new Request("https://API.helioapp.dev/x"))).rejects.toThrow(
      /api\.helioapp\.dev/,
    );
  });

  it("does not refuse other hosts (they fail on their own: nothing listens)", async () => {
    await expect(fetch("http://127.0.0.1:1/")).rejects.not.toThrow(/api\.helioapp\.dev/);
  });
});
