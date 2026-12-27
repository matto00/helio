// HEL-2283: the source-page shape of the Twitch return record. It stores no path: the reader builds one from a UUID-checked id.

import { takeTwitchReturnRecord, TWITCH_RETURN_KEY, twitchReturnNotice } from "./twitchReturnState";

const ID = "3f2b8c1a-9d4e-4a7b-8c6f-1e2d3a4b5c6d";

function store(record: object) {
  window.sessionStorage.setItem(
    TWITCH_RETURN_KEY,
    JSON.stringify({ userId: "user-1", savedAt: Date.now(), ...record }),
  );
}

const page = { id: ID, name: "My stream" };

beforeEach(() => window.sessionStorage.clear());

describe("the Twitch source-page return record", () => {
  it("builds the source's own path and is spent", () => {
    store({ sourcePage: page });
    expect(takeTwitchReturnRecord("user-1")).toMatchObject({
      kind: "sourcePage",
      returnPath: `/sources/${ID}`,
      sourcePage: page,
    });
    expect(window.sessionStorage.getItem(TWITCH_RETURN_KEY)).toBeNull();
  });

  it("ignores a stored path", () => {
    store({ sourcePage: page, returnPath: "//evil.example" });
    expect(takeTwitchReturnRecord("user-1")?.returnPath).toBe(`/sources/${ID}`);
  });

  it.each(["//evil.example", "../settings", "abc", `${ID}/..`, `${ID}?x=1`, ""])(
    "reads nothing for the id %p, even beside a local path",
    (id) => {
      store({ sourcePage: { id, name: "x" }, returnPath: "/sources", values: {} });
      expect(takeTwitchReturnRecord("user-1")).toBeNull();
    },
  );

  it("reads nothing for another user", () => {
    store({ sourcePage: page });
    expect(takeTwitchReturnRecord("user-2")).toBeNull();
  });

  it("reads nothing once it is over 15 minutes old", () => {
    store({ sourcePage: page, savedAt: Date.now() - 16 * 60 * 1000 });
    expect(takeTwitchReturnRecord("user-1")).toBeNull();
  });

  it("tells the user to preview the source, promising no more", () => {
    store({ sourcePage: page });
    expect(twitchReturnNotice("connected", takeTwitchReturnRecord("user-1"))).toEqual({
      tone: "success",
      message: "Twitch connected. Preview My stream to check it.",
    });
  });
});
