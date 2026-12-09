import { readFileSync } from "node:fs";
import { resolve } from "node:path";

import Ajv2020 from "ajv/dist/2020";

import { httpClient } from "../../../services/httpClient";
import { resolveAppearance } from "../../../theme/appearancePrefs";
import type { PreferencesPatch, User } from "../types/user";
import { getMeRequest, patchShellPreferencesRequest } from "./authService";

// The client half of the canvas preference wire seam. The fixtures under `shared-test-fixtures/user-preferences/` are
// asserted by the backend spec UserPreferencesCanvasRoutesSpec to be exactly what the real routes read and write. Here the
// same files are validated against the committed schemas and fed through the client's service and appearance resolution,
// so a rename of the field on either side fails one of the two.

jest.mock("../../../services/httpClient", () => ({
  httpClient: { get: jest.fn(), patch: jest.fn() },
}));

const root = resolve(__dirname, "../../../../..");
const readJson = (p: string): unknown => JSON.parse(readFileSync(resolve(root, p), "utf8"));
const fixture = (name: string): unknown =>
  readJson(`shared-test-fixtures/user-preferences/${name}`);

const ajv = new Ajv2020({ allErrors: true, validateFormats: false });
const compile = (p: string) => ajv.compile(readJson(`schemas/auth/${p}`) as object);
const requestSchema = compile("update-user-preferences-request.schema.json");
const prefsSchema = compile("user-preferences.schema.json");

const patchMock = jest.mocked(httpClient.patch);
const getMock = jest.mocked(httpClient.get);

describe("canvas preference wire (client half)", () => {
  beforeEach(() => jest.clearAllMocks());

  it("the /api/auth/me fixture validates and its canvas resolves to the stored style", async () => {
    const me = fixture("me-canvas-set.json") as User;
    expect(prefsSchema(me.preferences)).toBe(true);
    getMock.mockResolvedValue({ data: me });
    const user = await getMeRequest();
    expect(user.preferences?.canvas).toBe("grain");
    expect(resolveAppearance(user.preferences ?? {}).canvas).toBe("grain");
  });

  it("an absent canvas (the clear response) resolves to the default plain", async () => {
    const response = fixture("canvas-clear-response.json");
    expect(prefsSchema(response)).toBe(true);
    patchMock.mockResolvedValue({ data: response });
    const prefs = await patchShellPreferencesRequest({ canvas: "grain" });
    expect(prefs.canvas).toBeUndefined();
    expect(resolveAppearance(prefs).canvas).toBe("plain");
  });

  it("sends the set request body unchanged and returns the set response", async () => {
    const request = fixture("canvas-set-request.json") as PreferencesPatch;
    expect(requestSchema(request)).toBe(true);
    const response = fixture("canvas-set-response.json");
    patchMock.mockResolvedValue({ data: response });
    const prefs = await patchShellPreferencesRequest(request);
    expect(patchMock).toHaveBeenCalledWith(
      "/api/users/me/preferences",
      fixture("canvas-set-request.json"),
    );
    expect(prefs).toEqual(response);
    expect(prefs.canvas).toBe("grain");
  });

  it("the clear request is a null canvas and the unknown request is refused by the request schema", () => {
    expect(requestSchema(fixture("canvas-clear-request.json"))).toBe(true);
    expect(fixture("canvas-clear-request.json")).toEqual({ canvas: null });
    expect(requestSchema(fixture("canvas-unknown-request.json"))).toBe(false);
  });
});
