import { readFileSync } from "node:fs";
import { resolve } from "node:path";

import Ajv2020 from "ajv/dist/2020";

import { httpClient } from "../../../services/httpClient";
import {
  GoogleSheetsGrantStartError,
  disconnectGoogleSheetsGrant,
  getGoogleSheetsGrantStatus,
  startGoogleSheetsGrant,
} from "./googleSheetsGrantService";

// The start answer is `GoogleOAuthStartResponse` (schemas/auth/google-oauth-start-response.schema.json). GoogleSheetsOAuthStartSpec
// validates the real route's body against this same schema, so the stub below and the backend cannot drift apart.
const root = resolve(__dirname, "../../../../..");
const startSchema = new Ajv2020({ allErrors: true, validateFormats: false }).compile(
  JSON.parse(
    readFileSync(resolve(root, "schemas/auth/google-oauth-start-response.schema.json"), "utf8"),
  ) as object,
);
const REAL_START_BODY = {
  authorizationUrl: "https://accounts.google.com/o/oauth2/v2/auth?state=s&code_challenge=c",
};

jest.mock("../../../services/httpClient", () => ({
  httpClient: { get: jest.fn(), post: jest.fn(), delete: jest.fn() },
}));
const http = jest.mocked(httpClient);

function axiosFailure(status: number, data: unknown) {
  return Object.assign(new Error("boom"), { isAxiosError: true, response: { status, data } });
}

beforeEach(() => jest.resetAllMocks());

describe("googleSheetsGrantService", () => {
  it("reads the grant status from GET /api/google-sheets/oauth", async () => {
    http.get.mockResolvedValue({ data: { connected: true, scopes: ["a"] } });
    await expect(getGoogleSheetsGrantStatus()).resolves.toEqual({
      connected: true,
      scopes: ["a"],
    });
    expect(http.get).toHaveBeenCalledWith("/api/google-sheets/oauth");
  });

  it("starts the grant with POST /api/google-sheets/oauth/start and returns the authorizationUrl", async () => {
    http.post.mockResolvedValue({ data: REAL_START_BODY });
    await expect(startGoogleSheetsGrant()).resolves.toBe(REAL_START_BODY.authorizationUrl);
    expect(http.post).toHaveBeenCalledWith("/api/google-sheets/oauth/start");
  });

  it("the grant status bodies used across the tests and the e2e are the contract's shapes", () => {
    const statusSchema = new Ajv2020({ allErrors: true, validateFormats: false }).compile(
      JSON.parse(
        readFileSync(
          resolve(root, "schemas/auth/google-sheets-grant-status-response.schema.json"),
          "utf8",
        ),
      ) as object,
    );
    expect(statusSchema({ connected: false })).toBe(true);
    expect(statusSchema({ connected: true, scopes: ["spreadsheets.readonly"] })).toBe(true);
    expect(statusSchema({ connected: "yes" })).toBe(false);
  });

  it("the stubbed start body is the contract's shape (the backend spec validates the real body against the same schema)", () => {
    expect(startSchema(REAL_START_BODY)).toBe(true);
    // The wrong shape this seam once shipped under is rejected by the contract.
    expect(startSchema({ url: REAL_START_BODY.authorizationUrl })).toBe(false);
  });

  it.each([
    ["no authorizationUrl", {}],
    ["the wrong key (url)", { url: "https://accounts.google.com/o/oauth2/v2/auth?state=s" }],
    ["a non-string authorizationUrl", { authorizationUrl: 7 }],
    ["an empty authorizationUrl", { authorizationUrl: "" }],
    ["a non-Google authorizationUrl", { authorizationUrl: "https://evil.example/o?state=s" }],
    ["a non-https authorizationUrl", { authorizationUrl: "http://accounts.google.com/o/oauth2" }],
  ])("a start answer with %s is a failed start that navigates nowhere", async (_label, data) => {
    http.post.mockResolvedValue({ data });
    const error = await startGoogleSheetsGrant().catch((e: unknown) => e);
    expect(error).toBeInstanceOf(GoogleSheetsGrantStartError);
    expect((error as GoogleSheetsGrantStartError).reason).toBe("other");
  });

  it.each([
    [503, { code: "GOOGLE_SHEETS_UNAVAILABLE", message: "raw server text" }, "unavailable"],
    [403, { code: "SESSION_REQUIRED", message: "raw server text" }, "other"],
    [500, { message: "raw server text" }, "other"],
  ])(
    "classifies a start failure %s as %s and carries no server text",
    async (status, data, reason) => {
      http.post.mockRejectedValue(axiosFailure(status, data));
      const error = await startGoogleSheetsGrant().catch((e: unknown) => e);
      expect(error).toBeInstanceOf(GoogleSheetsGrantStartError);
      expect((error as GoogleSheetsGrantStartError).reason).toBe(reason);
      expect((error as Error).message).not.toContain("raw server text");
    },
  );

  it("treats a network failure as another start failure", async () => {
    http.post.mockRejectedValue(new Error("Network Error"));
    const error = await startGoogleSheetsGrant().catch((e: unknown) => e);
    expect((error as GoogleSheetsGrantStartError).reason).toBe("other");
  });

  it("disconnects with DELETE /api/google-sheets/oauth", async () => {
    http.delete.mockResolvedValue({ status: 204 });
    await disconnectGoogleSheetsGrant();
    expect(http.delete).toHaveBeenCalledWith("/api/google-sheets/oauth");
  });

  it("says whether Google confirmed: a 204 is confirmed, the contract's 200 body is not", async () => {
    const body = { endedAtGoogle: false };
    const schema = new Ajv2020({ allErrors: true, validateFormats: false }).compile(
      JSON.parse(
        readFileSync(
          resolve(root, "schemas/auth/google-sheets-disconnect-response.schema.json"),
          "utf8",
        ),
      ) as object,
    );
    expect(schema(body)).toBe(true);
    http.delete.mockResolvedValue({ status: 204, data: "" });
    await expect(disconnectGoogleSheetsGrant()).resolves.toBe(true);
    http.delete.mockResolvedValue({ status: 200, data: body });
    await expect(disconnectGoogleSheetsGrant()).resolves.toBe(false);
  });
});
