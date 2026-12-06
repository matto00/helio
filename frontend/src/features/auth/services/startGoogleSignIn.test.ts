import { httpClient } from "../../../services/httpClient";
import { startGoogleSignIn } from "./authService";

jest.mock("../../../services/httpClient", () => ({ httpClient: { post: jest.fn() } }));

const post = jest.mocked(httpClient.post);
const CONSENT_URL =
  "https://accounts.google.com/o/oauth2/v2/auth?state=s1&code_challenge=c1&code_challenge_method=S256";

describe("startGoogleSignIn (HEL-1857)", () => {
  beforeEach(() => post.mockReset());

  it("POSTs the start path through httpClient and returns the authorizationUrl", async () => {
    post.mockResolvedValue({ data: { authorizationUrl: CONSENT_URL } });
    await expect(startGoogleSignIn()).resolves.toBe(CONSENT_URL);
    expect(post).toHaveBeenCalledWith("/api/auth/google/start");
  });

  it.each([
    ["no body", undefined],
    ["no authorizationUrl", {}],
    ["a non-string authorizationUrl", { authorizationUrl: 7 }],
    ["an empty authorizationUrl", { authorizationUrl: "" }],
    [
      "a non-Google authorizationUrl",
      { authorizationUrl: "https://evil.example/o/oauth2/v2/auth?state=s" },
    ],
    [
      "a non-https authorizationUrl",
      { authorizationUrl: "http://accounts.google.com/o/oauth2/v2/auth" },
    ],
  ])("rejects a malformed response: %s", async (_label, data) => {
    post.mockResolvedValue({ data });
    await expect(startGoogleSignIn()).rejects.toThrow();
  });

  it("propagates a request failure", async () => {
    post.mockRejectedValue(new Error("Network Error"));
    await expect(startGoogleSignIn()).rejects.toThrow("Network Error");
  });
});
