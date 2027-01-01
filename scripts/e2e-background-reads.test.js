// HEL-517: the browser tests' request counter keeps the app's background unread-count read apart, and only that one.
const { ApiRequestCounter } = require("../e2e/support/apiRequestCounter");

describe("ApiRequestCounter and the background alert read", () => {
  it("counts only GET /api/alert-inbox/status apart, and adds it back in the window with background", () => {
    const counter = new ApiRequestCounter();
    counter.record("GET", "http://localhost:7148/api/alert-inbox/status?since=x");
    counter.record("GET", "http://localhost:7148/api/alert-inbox");
    counter.record("POST", "http://localhost:7148/api/alert-inbox/status");
    counter.record("GET", "http://localhost:7148/api/alert-inbox/status/extra");

    expect(counter.report()).toMatchObject({
      total: 3,
      maxWindow: 3,
      background: 1,
      maxWindowWithBackground: 4,
    });
  });
});
